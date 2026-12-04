package com.blackbox.service;

import com.blackbox.dto.*;
import com.blackbox.entity.*;
import com.blackbox.repository.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 실제 업무 생성/수정/배정과 PostgreSQL의 DB 시각·고유 제약·롤백을 잇는다. SMTP는 대역이다. */
@DataJpaTest(properties={"spring.jpa.hibernate.ddl-auto=validate","app.task-reminders.enabled=true"})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({TaskService.class,TaskWorkflowService.class,NotificationService.class,ProjectAccessChecker.class,JacksonAutoConfiguration.class})
class TaskPriorityNotificationDatabaseTest {
    @Autowired EntityManager em;
    @Autowired TaskService tasks;
    @Autowired NotificationService notices;
    @Autowired UserNotificationRepository rows;
    @Autowired PlatformTransactionManager manager;
    @MockitoBean ActivityLogService logs;
    @MockitoBean NotionService notion;
    @MockitoBean AlertService alerts;
    @MockitoBean DiscordNotificationService discord;
    @MockitoBean ScoreService scores;
    @MockitoBean DeliverableService deliverables;
    @MockitoBean EmailOutboxQueue queue;

    class Team {
        final User actor=ReviewFixtures.user(em,"합성 팀장"), peer=ReviewFixtures.user(em,"합성 담당"), second=ReviewFixtures.user(em,"합성 다른 담당");
        final Project project=ReviewFixtures.project(em,actor);
        Team() {
            ReviewFixtures.member(em,project,actor,"LEADER");
            ReviewFixtures.member(em,project,peer,"MEMBER");
            ReviewFixtures.member(em,project,second,"MEMBER"); em.flush();
        }
        Task create(String priority,List<UUID> assignees) {
            var result=tasks.createTask(project.getId(),new CreateTaskRequest("합성 우선순위 업무",null,priority,null,null,assignees,"TODO",null,null,null),actor);
            return em.find(Task.class,result.id());
        }
        void change(Task task,String priority) {
            tasks.updateTask(project.getId(),task.getId(),new UpdateTaskRequest(null,"합성 설명",priority,null,null,null,null,false,false,null),actor);
        }
        void assign(Task task,UUID...ids) {
            tasks.setAssignees(project.getId(),task.getId(),new AssignTaskRequest(List.of(ids)),actor);
        }
    }

    @Test void creationKeepsAssignmentAndAddsExactlyOneAppPriorityPerOtherAssignee() {
        var t=new Team(); var task=t.create("HIGH",List.of(t.actor.getId(),t.peer.getId(),t.peer.getId()));
        assertEquals(1,count(t,"TASK_ASSIGNED")); assertEquals(1,count(t,"TASK_PRIORITY_HIGH"));
        var n=priority(t).getFirst(); assertEquals(t.peer.getId(),n.getRecipientId());
        assertTrue(n.getEventKey().startsWith("TASK_PRIORITY_HIGH:ASSIGN:"+task.getId()+":"));
        assertTrue(n.getEventKey().endsWith(""+rows.assignedAtMicros(task.getId(),t.peer.getId()).orElseThrow()));
        verify(queue,never()).task(startsWith("TASK_PRIORITY_"),any(),any(),any(),any(),any());
    }

    @Test void realRaiseUsesRefreshedDatabaseTimeWhileSameLowerAndDescriptionAreSilent() {
        var t=new Team(); var task=t.create("MEDIUM",List.of(t.peer.getId()));
        t.change(task,"HIGH");
        var high=priority(t).getFirst();
        assertEquals(TaskPriorityNoticePolicy.changeKey(TaskPriorityNoticePolicy.Kind.TASK_PRIORITY_HIGH,task.getId(),task.getUpdatedAt()),high.getEventKey());
        t.change(task,"HIGH"); t.change(task,null); t.change(task,"LOW");
        assertEquals(1,count(t,"TASK_PRIORITY_HIGH"));
        t.change(task,"URGENT"); assertEquals(1,count(t,"TASK_PRIORITY_URGENT"));
        verify(queue,never()).task(startsWith("TASK_PRIORITY_"),any(),any(),any(),any(),any());
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void retainedAssigneesAreSilentButNewAndReassignedPeopleReceiveCurrentPriority() {
        // HTTP 요청마다 별도 트랜잭션이다. 배정 키는 해당 요청에서 생성된 DB 배정 시각이다.
        var tx=new TransactionTemplate(manager); var t=tx.execute(s->new Team());
        var task=tx.execute(s->t.create("URGENT",List.of(t.peer.getId())));
        tx.executeWithoutResult(s->{t.assign(task,t.peer.getId()); assertEquals(1,count(t,"TASK_PRIORITY_URGENT"));});
        tx.executeWithoutResult(s->{t.assign(task,t.peer.getId(),t.second.getId()); assertEquals(2,count(t,"TASK_PRIORITY_URGENT"));});
        tx.executeWithoutResult(s->t.assign(task));
        tx.executeWithoutResult(s->{t.assign(task,t.peer.getId()); assertEquals(3,count(t,"TASK_PRIORITY_URGENT"));});
    }

    @Test void replayOfSameSavedChangeUsesUniqueConstraintAndDoesNotQueueMail() {
        var t=new Team(); var task=t.create("MEDIUM",List.of(t.peer.getId()));
        t.change(task,"HIGH"); notices.priorityRaised(task,"MEDIUM",t.actor,List.of(t.peer));
        notices.priorityRaised(task,"MEDIUM",t.actor,List.of(t.peer));
        assertEquals(1,count(t,"TASK_PRIORITY_HIGH"));
        verify(queue,never()).task(startsWith("TASK_PRIORITY_"),any(),any(),any(),any(),any());
    }

    @Test void removedAndObserverMembersAreExcludedAndUnassignedHasNoFallback() {
        var t=new Team(); var task=t.create("MEDIUM",List.of(t.peer.getId(),t.second.getId()));
        em.createQuery("delete from ProjectMember m where m.project=:p and m.user=:u").setParameter("p",t.project).setParameter("u",t.peer).executeUpdate();
        var m=em.createQuery("select m from ProjectMember m where m.project=:p and m.user=:u",ProjectMember.class).setParameter("p",t.project).setParameter("u",t.second).getSingleResult();
        m.setRole("OBSERVER"); em.flush();
        t.change(task,"URGENT"); assertTrue(priority(t).isEmpty());
        var empty=t.create("HIGH",List.of()); assertNotNull(empty.getId()); assertTrue(priority(t).isEmpty());
    }

    @Test void oldUnknownPriorityCanBeEditedWithoutInventingARaise() {
        var t=new Team(); var task=t.create("MEDIUM",List.of(t.peer.getId()));
        task.setPriority("LEGACY"); em.flush(); t.change(task,"HIGH");
        assertEquals("HIGH",task.getPriority()); assertTrue(priority(t).isEmpty());
    }

    @Test void confirmedDeliverableRejectsPriorityChangeBeforeNotification() {
        var t=new Team(); var task=t.create("MEDIUM",List.of(t.peer.getId()));
        var d=ReviewFixtures.deliverable(em,t.project,"합성 제출물");
        var file=ReviewFixtures.file(em,t.project,t.actor,"합성.txt",1,'a');
        var round=ReviewFixtures.round(em,d,1,file,t.actor,"APPROVED");
        em.persist(DeliverableConfirmation.of(round,t.actor,OffsetDateTime.now()));
        task.setDeliverable(d); em.flush();
        assertThrows(ResponseStatusException.class,()->t.change(task,"HIGH")); assertTrue(priority(t).isEmpty());
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentRaiseRequestsLeaveOnlyOnePriorityNotification() throws Exception {
        var tx=new TransactionTemplate(manager); var t=tx.execute(s->new Team());
        var task=tx.execute(s->t.create("MEDIUM",List.of(t.peer.getId())));
        var ready=new CountDownLatch(2); var start=new CountDownLatch(1);
        try (var pool=Executors.newFixedThreadPool(2)) {
            Callable<Void> raise=()->{ready.countDown(); assertTrue(start.await(10,TimeUnit.SECONDS));
                tx.executeWithoutResult(s->t.change(task,"HIGH"));return null;};
            var first=pool.submit(raise); var second=pool.submit(raise);
            assertTrue(ready.await(10,TimeUnit.SECONDS)); start.countDown();
            first.get(20,TimeUnit.SECONDS); second.get(20,TimeUnit.SECONDS);
        }
        tx.executeWithoutResult(s->assertEquals(1,count(t,"TASK_PRIORITY_HIGH")));
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void rollbackRemovesBothTheTaskChangeAndItsAppNotification() {
        var tx=new TransactionTemplate(manager); var t=tx.execute(s->new Team());
        UUID id=tx.execute(s->t.create("MEDIUM",List.of(t.peer.getId())).getId());
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
            t.change(em.find(Task.class,id),"HIGH");
            assertEquals(1,count(t,"TASK_PRIORITY_HIGH")); throw new IllegalStateException("합성 후속 처리 실패");
        }));
        tx.executeWithoutResult(s->{assertEquals(0,count(t,"TASK_PRIORITY_HIGH"));assertEquals("MEDIUM",em.find(Task.class,id).getPriority());});
    }

    List<UserNotification> priority(Team t) { em.flush(); return rows.findAll().stream().filter(n->n.getProjectId().equals(t.project.getId())&&n.getType().startsWith("TASK_PRIORITY_")).toList(); }
    long count(Team t,String type) { em.flush();return rows.findAll().stream().filter(n->n.getProjectId().equals(t.project.getId())&&n.getType().equals(type)).count(); }
}
