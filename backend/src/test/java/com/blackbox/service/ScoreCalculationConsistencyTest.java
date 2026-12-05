package com.blackbox.service;

import com.blackbox.entity.Project;
import com.blackbox.entity.User;
import com.blackbox.exception.CodedException;
import com.blackbox.repository.ProjectRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.blackbox.repository.ReviewFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 실제 DB의 독립 트랜잭션으로 경쟁을 재현한다. 외부 알림은 호출하지 않는다. */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.show-sql=false"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({ScoreService.class, ScoreSnapshotService.class, ScoreReviewActivityReader.class,
        ProjectAccessChecker.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ScoreCalculationConsistencyTest {
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean ScoreService scores;
    @MockitoSpyBean ScoreSnapshotService snapshots;
    @MockitoSpyBean ProjectRepository projects;
    @MockitoSpyBean ProjectAccessChecker access;
    @MockitoBean AlertService alerts;
    final List<UUID> fixtures = new ArrayList<>();

    Project team() {
        Project result = new TransactionTemplate(transactions).execute(status -> {
            User leader = user(em, "합성 계산 팀장");
            Project p = project(em, leader);
            member(em, p, leader, "LEADER");
            member(em, p, user(em, "합성 계산 팀원"), "MEMBER");
            em.flush();
            return p;
        });
        fixtures.add(result.getId());
        return result;
    }

    @AfterEach void cleanOnlyThisTestsSyntheticScoresAndArchiveProjects() {
        for (UUID id : fixtures) {
            // 다른 검사가 점수 테이블의 빈 상태를 전제로 한다. 이번 메서드가 만든 점수만 정리한다.
            jdbc.update("delete from contribution_scores where project_id = ?", id);
            jdbc.update("update projects set archived_at = now(), archived_by = created_by where id = ?", id);
        }
    }

    long rows(Project p) {
        return jdbc.queryForObject("select count(*) from contribution_scores where project_id = ?",
                Long.class, p.getId());
    }

    @Test void concurrentCalculationsOfTheSameProjectWaitBeforeReadingAndBothCommit() throws Exception {
        Project p = team();
        CountDownLatch firstReading = new CountDownLatch(1), releaseFirst = new CountDownLatch(1);
        CountDownLatch secondAtEntry = new CountDownLatch(1), secondReading = new CountDownLatch(1);
        AtomicInteger entries = new AtomicInteger(), reads = new AtomicInteger();
        doAnswer(call -> {
            if (entries.incrementAndGet() == 2) secondAtEntry.countDown();
            return call.callRealMethod();
        }).when(scores).recalculate(any(Project.class));
        doAnswer(call -> {
            if (reads.incrementAndGet() == 1) {
                firstReading.countDown();
                assertTrue(releaseFirst.await(10, TimeUnit.SECONDS));
            } else secondReading.countDown();
            return call.callRealMethod();
        }).when(AopTestUtils.<ScoreSnapshotService>getUltimateTargetObject(snapshots)).read(any(), anyList());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> scores.recalculate(p.getId()));
            try {
                assertTrue(firstReading.await(10, TimeUnit.SECONDS));
                var second = pool.submit(() -> scores.recalculate(p.getId()));
                assertTrue(secondAtEntry.await(10, TimeUnit.SECONDS));
                boolean overlapped = secondReading.await(500, TimeUnit.MILLISECONDS);
                releaseFirst.countDown();
                assertEquals(2, first.get(10, TimeUnit.SECONDS).size());
                assertEquals(2, second.get(10, TimeUnit.SECONDS).size());
                assertFalse(overlapped, "같은 프로젝트는 첫 계산이 끝난 뒤 다음 집계를 읽는다");
            } finally { releaseFirst.countDown(); }
        }
        assertEquals(2, rows(p));
        assertEquals(2, reads.get());
    }

    @Test void batchFailureRollsBackOnlyThatProjectAndStillCommitsTheNext() {
        Project failed = team(), healthy = team();
        when(projects.findAll()).thenReturn(List.of(failed, healthy));
        // 점수를 저장한 다음 실제 DB 오류로 트랜잭션을 실패시킨다.
        doAnswer(call -> {
            Project p = call.getArgument(0);
            if (p.getId().equals(failed.getId())) {
                em.createNativeQuery("select 1 / 0").getSingleResult();
            }
            return null;
        }).when(alerts).checkAlerts(any(), anyList(), anyList(), anyMap());
        assertDoesNotThrow(() -> scores.recalculateAll());
        assertEquals(0, rows(failed), "실패한 프로젝트의 중간 점수는 남지 않는다");
        assertEquals(2, rows(healthy), "다음 프로젝트는 별도로 커밋한다");
    }

    @Test void calculationOfAnotherProjectCanCommitWhileTheFirstIsWaiting() throws Exception {
        Project firstProject = team(), otherProject = team();
        CountDownLatch firstReading = new CountDownLatch(1), releaseFirst = new CountDownLatch(1);
        doAnswer(call -> {
            Project p = call.getArgument(0);
            if (p.getId().equals(firstProject.getId())) {
                firstReading.countDown();
                assertTrue(releaseFirst.await(10, TimeUnit.SECONDS));
            }
            return call.callRealMethod();
        }).when(AopTestUtils.<ScoreSnapshotService>getUltimateTargetObject(snapshots)).read(any(), anyList());
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> scores.recalculate(firstProject.getId()));
            try {
                assertTrue(firstReading.await(10, TimeUnit.SECONDS));
                var other = pool.submit(() -> scores.recalculate(otherProject.getId()));
                assertEquals(2, other.get(5, TimeUnit.SECONDS).size());
                assertEquals(2, rows(otherProject));
                assertFalse(first.isDone());
                releaseFirst.countDown();
                assertEquals(2, first.get(10, TimeUnit.SECONDS).size());
            } finally { releaseFirst.countDown(); }
        }
        assertEquals(2, rows(firstProject));
    }

    @Test void archiveCommittedWhileCalculationWaitsPreventsScoreWrites() throws Exception {
        archiveRace(false);
    }

    @Test void manualRequestRechecksArchiveAfterWaitingAndKeepsTheCodedConflict() throws Exception {
        archiveRace(true);
    }

    private void archiveRace(boolean manual) throws Exception {
        Project p = team();
        CountDownLatch archiveWritten = new CountDownLatch(1), releaseArchive = new CountDownLatch(1);
        CountDownLatch calculationAtEntry = new CountDownLatch(1);
        if (manual) {
            doAnswer(call -> {
                Object result = call.callRealMethod();
                calculationAtEntry.countDown();
                return result;
            }).when(access).requireContributor(any(), any());
        } else {
            doAnswer(call -> {
                calculationAtEntry.countDown();
                return call.callRealMethod();
            }).when(scores).recalculate(any(Project.class));
        }
        try (var pool = Executors.newFixedThreadPool(2)) {
            var archive = pool.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                Project locked = em.find(Project.class, p.getId(), LockModeType.PESSIMISTIC_WRITE);
                locked.setArchivedAt(OffsetDateTime.now());
                locked.setArchivedBy(locked.getCreatedBy().getId());
                em.flush(); archiveWritten.countDown();
                try { assertTrue(releaseArchive.await(10, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
            }));
            try {
                assertTrue(archiveWritten.await(10, TimeUnit.SECONDS));
                var calculation = pool.submit(() -> manual
                        ? scores.recalculate(p.getId(), p.getCreatedBy()) : scores.recalculate(p.getId()));
                assertTrue(calculationAtEntry.await(10, TimeUnit.SECONDS));
                releaseArchive.countDown();
                archive.get(10, TimeUnit.SECONDS);
                if (manual) {
                    var failure = assertThrows(ExecutionException.class, () -> calculation.get(10, TimeUnit.SECONDS));
                    var conflict = assertInstanceOf(CodedException.class, failure.getCause());
                    assertEquals("PROJECT_ARCHIVED", conflict.getCode());
                } else assertTrue(calculation.get(10, TimeUnit.SECONDS).isEmpty());
            } finally { releaseArchive.countDown(); }
        }
        assertEquals(0, rows(p));
        verifyNoInteractions(alerts);
    }
}
