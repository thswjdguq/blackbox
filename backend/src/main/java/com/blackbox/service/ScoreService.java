package com.blackbox.service;

import com.blackbox.dto.ScoreResponse;
import com.blackbox.entity.*;
import com.blackbox.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class ScoreService {

    private static final Logger log = LoggerFactory.getLogger(ScoreService.class);

    private final ProjectRepository          projectRepository;
    private final ProjectMemberRepository    projectMemberRepository;
    private final ContributionScoreRepository scoreRepository;
    private final MeetingRepository          meetingRepository;
    private final MeetingAttendeeRepository  attendeeRepository;
    private final TaskAssigneeRepository     taskAssigneeRepository;
    private final ScoreSnapshotService       snapshots;
    private final AlertService               alertService;
    private final ProjectAccessChecker      accessChecker;
    private final EntityManager             entityManager;
    private final TransactionTemplate       projectTransaction;

    public ScoreService(ProjectRepository projectRepository,
                        ProjectMemberRepository projectMemberRepository,
                        ContributionScoreRepository scoreRepository,
                        MeetingRepository meetingRepository,
                        MeetingAttendeeRepository attendeeRepository,
                        TaskAssigneeRepository taskAssigneeRepository,
                        ScoreSnapshotService snapshots,
                        AlertService alertService,
                        ProjectAccessChecker accessChecker,
                        EntityManager entityManager,
                        PlatformTransactionManager transactionManager) {
        this.projectRepository       = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.scoreRepository         = scoreRepository;
        this.meetingRepository       = meetingRepository;
        this.attendeeRepository      = attendeeRepository;
        this.taskAssigneeRepository  = taskAssigneeRepository;
        this.snapshots               = snapshots;
        this.alertService            = alertService;
        this.accessChecker           = accessChecker;
        this.entityManager           = entityManager;
        this.projectTransaction      = new TransactionTemplate(transactionManager);
        this.projectTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ── 전체 프로젝트 일괄 재계산 (스케줄러 호출) ────────────────────────

    public void recalculateAll() {
        List<Project> projects = projectRepository.findAll();
        for (Project p : projects) {
            if (p.isArchived()) continue;
            try {
                // 실패는 이 프로젝트의 트랜잭션 밖에서 잡아 다음 프로젝트의 저장을 보장한다.
                projectTransaction.executeWithoutResult(status -> recalculate(p.getId()));
            } catch (Exception e) {
                log.error("Score recalculation failed for project {}: {}", p.getId(), e.getMessage());
            }
        }
    }

    // ── 단일 프로젝트 재계산 (수동 트리거 / 스케줄러) ────────────────────

    @Transactional
    public List<ScoreResponse> recalculate(UUID projectId, User user) {
        Project project = accessChecker.getProject(projectId);
        // HTTP 요청은 참여·쓰기 권한을 먼저 확인한다. 내부 스케줄러 경로와 구별한다.
        accessChecker.requireContributor(project, user);
        Project locked = lockProject(project.getId());
        accessChecker.requireContributor(locked, user);
        return calculate(locked);
    }

    /** 내부 스케줄러·업무 이벤트 전용. HTTP 요청은 사용자 인자를 받는 메서드를 사용한다. */
    @Transactional
    public List<ScoreResponse> recalculate(UUID projectId) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new IllegalArgumentException("프로젝트 없음: " + projectId));
        return recalculate(project);
    }

    @Transactional
    public List<ScoreResponse> recalculate(Project candidate) {
        return calculate(lockProject(candidate.getId()));
    }

    private Project lockProject(UUID projectId) {
        // 업무 쓰기와 같은 프로젝트 행을 먼저 잠근다. 첫 점수 행이 없는 경우도 직렬화한다.
        Project project = entityManager.find(Project.class, projectId, LockModeType.PESSIMISTIC_WRITE);
        if (project == null) throw new IllegalArgumentException("프로젝트 없음: " + projectId);
        // 잠금을 기다리기 전 읽은 엔티티가 영속성 컨텍스트에 있을 수 있다(K-60 보관 재확인).
        entityManager.refresh(project);
        return project;
    }

    private List<ScoreResponse> calculate(Project project) {
        // 정기 실행 외 커밋 후 비동기 진입도 보관 뒤에는 점수·경보를 저장하지 않는다(K-60).
        if (project.isArchived()) return List.of();
        // 조회에서만 숨기지 않고 계산과 저장도 현재 팀장·팀원으로 한정한다. 옛 관찰자 기록은 삭제하지 않는다.
        List<ProjectMember> members = projectMemberRepository.findByProject(project).stream()
                .filter(ProjectAccessChecker::canContribute).toList();
        if (members.isEmpty()) return List.of();

        var extra = snapshots.read(project, members);

        // 전체 회의 수 (회의 참석율 계산 기준)
        long totalMeetings = meetingRepository.findByProjectOrderByMeetingDateDesc(project).size();

        // DB와 POST/GET의 시각을 UTC·마이크로초로 맞춘다. 옛 행의 시각/버전은 조회에서 바꾸지 않는다.
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
        List<ContributionScore> savedScores = new ArrayList<>();

        for (ProjectMember pm : members) {
            User u = pm.getUser();
            var details = extra.getOrDefault(u.getId(), ScoreSnapshotService.Extra.EMPTY);

            // ── 1. 태스크 완료 참여 여부 ──────────────────────────────────
            long taskDone = taskAssigneeRepository.countDoneByProjectAndUser(project, u);
            boolean taskParticipated = taskDone > 0;

            // ── 2. 회의 참석 여부 (50% 이상 체크인) ───────────────────────
            boolean meetingParticipated;
            long checkedIn = 0;
            if (totalMeetings == 0) {
                meetingParticipated = false;
            } else {
                checkedIn = attendeeRepository.countCheckedInByProjectAndUser(project, u);
                meetingParticipated = (double) checkedIn / totalMeetings >= 0.5;
            }

            // ── 3. 파일 업로드 여부 ───────────────────────────────────────
            boolean fileParticipated = details.fileUploads() > 0;

            // ── 4. 액션아이템 완료 여부 ───────────────────────────────────
            long actionDone = taskAssigneeRepository.countDoneActionItemsByProjectAndUser(project, u);
            boolean actionParticipated = actionDone > 0;

            // ── 종합 판정 ─────────────────────────────────────────────────
            int count = (taskParticipated ? 1 : 0)
                    + (meetingParticipated ? 1 : 0)
                    + (fileParticipated    ? 1 : 0)
                    + (actionParticipated  ? 1 : 0);

            String level = count == 4 ? "FULL"
                         : count >= 2 ? "PARTIAL"
                         :              "NONE";

            // ── 저장 ──────────────────────────────────────────────────────
            ContributionScore score = scoreRepository.findByProjectAndUser(project, u)
                    .orElseGet(() -> {
                        ContributionScore s = new ContributionScore();
                        s.setProject(project);
                        s.setUser(u);
                        return s;
                    });

            score.setTaskParticipated(taskParticipated);
            score.setMeetingParticipated(meetingParticipated);
            score.setFileParticipated(fileParticipated);
            score.setActionParticipated(actionParticipated);
            score.setParticipationLevel(level);
            score.setCalculatedAt(now);
            score.setItems(ScoreSnapshotService.items(score, details, taskDone, checkedIn, totalMeetings, actionDone));
            score.setCriteriaVersion(ScoreSnapshotService.CRITERIA_VERSION);
            score.setPeriodFrom(pm.getJoinedAt());
            savedScores.add(scoreRepository.save(score));
        }

        // 경보 감지
        Map<UUID, ScoreReviewActivityReader.Counts> reviews = new HashMap<>();
        extra.forEach((id, facts) -> reviews.put(id, facts.reviews()));
        alertService.checkAlerts(project, members, savedScores, Map.copyOf(reviews));

        // 응답도 화면 경보와 같이 현재 팀장·팀원만 보여 준다(관찰자 제외).
        Set<UUID> contributors = contributorIds(members);
        return savedScores.stream().filter(s -> contributors.contains(s.getUser().getId()))
                .map(ScoreResponse::from).toList();
    }

    // ── 태스크 완료 이벤트용 비동기 재계산 ─────────────────────────────────

    @Async
    @Transactional
    public void recalculateAsync(UUID projectId) {
        // 같은 객체의 recalculate 호출은 트랜잭션 프록시를 거치지 않는다.
        // 비동기 작업의 진입점에서 시작해야 지연 조회와 점수·경보 저장이 한 트랜잭션에 속한다.
        // 실패는 밖으로 전달하여 전체 롤백하고 Spring의 비동기 예외 처리기에 기록한다.
        recalculate(projectId);
    }

    // ── 조회 ──────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ScoreResponse> getScores(UUID projectId, User user) {
        Project project = accessChecker.getProject(projectId);
        accessChecker.requireMember(project, user);
        Set<UUID> contributors = contributorIds(projectMemberRepository.findByProject(project));
        return scoreRepository.findByProjectOrderByTotalScoreDesc(project).stream()
                .filter(s -> contributors.contains(s.getUser().getId()))
                .map(ScoreResponse::from)
                .toList();
    }

    private static Set<UUID> contributorIds(List<ProjectMember> members) {
        return members.stream().filter(ProjectAccessChecker::canContribute)
                .map(m -> m.getUser().getId()).collect(Collectors.toSet());
    }
}
