package com.blackbox.service;

import com.blackbox.config.MailNotificationProperties;
import com.blackbox.entity.*;
import com.blackbox.repository.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static com.blackbox.repository.ReviewFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DataJpaTest(showSql=false,properties={"spring.jpa.hibernate.ddl-auto=validate","app.task-reminders.enabled=true"})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({EmailOutboxQueue.class,EmailOutboxRepository.class,EmailDeliveryRepository.class,EmailNotificationPreferenceStore.class,TaskReminderDatabaseTest.Config.class})
@Transactional(propagation=Propagation.NOT_SUPPORTED)
class TaskReminderDatabaseTest {
    @TestConfiguration static class Config { @Bean MailNotificationProperties mail(){return new MailNotificationProperties();} }
    @Autowired EntityManager em;
    @Autowired TaskRepository tasks;
    @Autowired TaskAssigneeRepository assignees;
    @Autowired ProjectMemberRepository members;
    @Autowired UserNotificationRepository notifications;
    @Autowired EmailOutboxQueue queue;
    @Autowired EmailNotificationPreferenceStore preferences;
    @Autowired PlatformTransactionManager manager;
    @Autowired MailNotificationProperties mail;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmailDeliveryRepository deliveries;
    @Autowired ObjectProvider<EmailDeliveryAuthorization> authorizations;
    @Autowired ObjectProvider<EmailNotificationTransport> transports;
    @MockitoBean EmailDeliveryAuthorization authorization;
    @MockitoBean EmailNotificationTransport transport;
    @MockitoSpyBean EmailOutboxRepository outbox;
    static final OffsetDateTime NOW=LocalDate.now().plusDays(3).atTime(12,0).atZone(TaskReminderSchedule.ZONE).toOffsetDateTime();
    final Clock clock=Clock.fixed(NOW.toInstant(),ZoneOffset.UTC);
    TaskReminderScanner scanner;
    TransactionTemplate tx;
    final Set<UUID> fixtureProjects=new HashSet<>();
    record Team(Project project,User leader,User worker,Task task) {}
    @BeforeEach void prepare(){
        tx=new TransactionTemplate(manager);mail.setEnabled(true);mail.setRecipientAllowlist(List.of());
        scanner=new TaskReminderScanner(tasks,assignees,members,notifications,queue,em,manager,true,clock);
    }
    @AfterEach void closeFixtures(){
        // 합성 기록은 남기되 다음 검사가 이미 끝난 프로젝트를 계속 스캔하지 않게 한다.
        tx.executeWithoutResult(s->{for(var id:fixtureProjects)jdbc.update("UPDATE projects SET archived_at=COALESCE(archived_at,CURRENT_TIMESTAMP),archived_by=COALESCE(archived_by,created_by) WHERE id=?",id);});
    }
    Team team(){return tx.execute(s->{
        var leader=user(em,"합성 팀장");var worker=user(em,"합성 담당자");var p=project(em,leader);
        leader.setEmail(UUID.randomUUID()+"@example.test");worker.setEmail(UUID.randomUUID()+"@example.test");
        member(em,p,leader,"LEADER");member(em,p,worker,"MEMBER");
        em.flush(); // JDBC로 동의를 기록하기 전에 JPA의 합성 계정 INSERT를 DB에 반영한다.
        mail.setRecipientAllowlist(List.of(worker.getEmail(),leader.getEmail()));
        for(var u:List.of(worker,leader)){
            preferences.update(u.getId(),true,TaskReminderConsentPolicy.NOTICE_VERSION,NOW.minusDays(1));
            when(authorization.current(u.getId())).thenReturn(Optional.of(new EmailDeliveryAuthorization.State(u.getEmail(),true,NOW.minusDays(1),NOW.minusDays(2))));
        }
        var t=task(p,leader,worker,NOW.toLocalDate());em.flush();fixtureProjects.add(p.getId());return new Team(p,leader,worker,t);
    });}
    Task task(Project p,User owner,User worker,LocalDate due){
        var task=new Task();task.setProject(p);task.setCreatedBy(owner);task.setTitle("합성 마감 자료");task.setStatus("IN_PROGRESS");task.setPriority("MEDIUM");task.setDueDate(due);em.persist(task);
        if(worker!=null){var a=new TaskAssignee();a.setTask(task);a.setUser(worker);em.persist(a);}return task;
    }
    void done(Task task,User reviewer){task.setStatus("DONE");task.setCompletionApprovedAt(NOW);task.setCompletionApprovedBy(reviewer);task.setCompletedAt(NOW);}
    long count(String table,Team t){return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE project_id=?",Long.class,t.project.getId());}
    UserNotification notice(Team t){return tx.execute(s->notifications.findAll().stream().filter(n->n.getProjectId().equals(t.project.getId())).findFirst().orElseThrow());}
    TaskReminderEmailEligibility eligibility(Clock c,boolean enabled){return new TaskReminderEmailEligibility(mail,em,assignees,members,preferences,manager,enabled,c);}

    @Test void repeatedScanCreatesOneAutomaticAppAndMailSnapshot(){
        var t=team();scanner.scan();scanner.scan();
        assertEquals(1,count("user_notifications",t));assertEquals(1,count("notification_email_outbox",t));
        var n=notice(t);assertNull(n.getActorId());assertEquals("Team Blackbox",n.getActorName());
        assertEquals("TASK_DUE_TODAY",n.getType());assertEquals(t.worker.getId(),n.getRecipientId());
        tx.executeWithoutResult(s->em.find(Task.class,t.task.getId()).setTitle("수정된 합성 제목"));
        assertEquals("합성 마감 자료",notice(t).getTaskTitle());
        assertEquals(Optional.of(t.worker.getEmail()),eligibility(clock,true).currentRecipient(n));
    }

    @Test void fullyNotifiedTasksAreNotLockedAgainButNewAssigneesReenterTheCandidates(){
        var t=team();scanner.scan();
        var candidates=tasks.reminderCandidates(NOW.toLocalDate(),null,10_000);
        assertTrue(candidates.stream().noneMatch(c->c.getId().equals(t.task.getId())));
        var observed=spy(scanner);observed.scan();
        verify(observed,never()).publish(t.project.getId(),t.task.getId());
        tx.executeWithoutResult(s->{var a=new TaskAssignee();a.setTask(em.find(Task.class,t.task.getId()));a.setUser(em.find(User.class,t.leader.getId()));em.persist(a);});
        assertTrue(tasks.reminderCandidates(NOW.toLocalDate(),null,10_000).stream().anyMatch(c->c.getId().equals(t.task.getId())));
        scanner.scan();assertEquals(2,count("user_notifications",t));
        assertTrue(tasks.reminderCandidates(NOW.toLocalDate(),null,10_000).stream().noneMatch(c->c.getId().equals(t.task.getId())));
    }

    @Test void onlyCurrentThreeDateStagesAreScanned(){
        var t=team();tx.executeWithoutResult(s->{
            var p=em.find(Project.class,t.project.getId());var leader=em.find(User.class,t.leader.getId());var worker=em.find(User.class,t.worker.getId());
            task(p,leader,worker,NOW.toLocalDate().minusDays(1));task(p,leader,worker,NOW.toLocalDate().plusDays(1));
            task(p,leader,worker,NOW.toLocalDate().minusDays(2));task(p,leader,worker,NOW.toLocalDate().plusDays(2));
            task(p,leader,worker,null);done(task(p,leader,worker,NOW.toLocalDate()),leader);task(p,leader,null,NOW.toLocalDate());
        });scanner.scan();assertEquals(3,count("user_notifications",t));assertEquals(3,count("notification_email_outbox",t));
        assertTrue(tasks.reminderCandidates(NOW.toLocalDate(),null,10_000).stream().noneMatch(c->c.getProjectId().equals(t.project.getId())));
    }

    @Test void dateChangesAreNewEventsButReturningToAnOldDateDoesNotRepeat(){
        var t=team();scanner.scan();tx.executeWithoutResult(s->em.find(Task.class,t.task.getId()).setDueDate(NOW.toLocalDate().plusDays(1)));
        scanner.scan();tx.executeWithoutResult(s->em.find(Task.class,t.task.getId()).setDueDate(NOW.toLocalDate()));scanner.scan();
        assertEquals(2,count("user_notifications",t));
    }

    @Test void newAssigneeGetsTheCurrentStageButReassignmentDoesNotRepeatIt(){
        var t=team();scanner.scan();tx.executeWithoutResult(s->{var a=new TaskAssignee();a.setTask(em.find(Task.class,t.task.getId()));a.setUser(em.find(User.class,t.leader.getId()));em.persist(a);});
        scanner.scan();assertEquals(2,count("user_notifications",t));
        tx.executeWithoutResult(s->jdbc.update("DELETE FROM task_assignees WHERE task_id=? AND user_id=?",t.task.getId(),t.worker.getId()));
        tx.executeWithoutResult(s->jdbc.update("INSERT INTO task_assignees(task_id,user_id) VALUES (?,?)",t.task.getId(),t.worker.getId()));
        scanner.scan();assertEquals(2,count("user_notifications",t));
    }

    @Test void disabledAndBeforeNineScansAreSilent(){
        var t=team();new TaskReminderScanner(tasks,assignees,members,notifications,queue,em,manager,false,clock).scan();
        var early=Clock.fixed(NOW.toLocalDate().atTime(8,59,59).atZone(TaskReminderSchedule.ZONE).toInstant(),ZoneOffset.UTC);
        new TaskReminderScanner(tasks,assignees,members,notifications,queue,em,manager,true,early).scan();assertEquals(0,count("user_notifications",t));
    }

    @ParameterizedTest @ValueSource(strings={"DONE","UNASSIGNED","ARCHIVE","OBSERVER","LEFT","CONFIRMED","DELETED"})
    void ineligibleTasksNeverGetAnAppNotification(String state){
        var t=team();tx.executeWithoutResult(s->{
            var task=em.find(Task.class,t.task.getId());var p=em.find(Project.class,t.project.getId());
            switch(state){
                case "DONE" -> done(task,em.find(User.class,t.leader.getId()));
                case "UNASSIGNED" -> jdbc.update("DELETE FROM task_assignees WHERE task_id=?",task.getId());
                case "ARCHIVE" -> {p.setArchivedAt(NOW);p.setArchivedBy(t.leader.getId());}
                case "OBSERVER" -> jdbc.update("UPDATE project_members SET role='OBSERVER' WHERE project_id=? AND user_id=?",p.getId(),t.worker.getId());
                case "LEFT" -> jdbc.update("DELETE FROM project_members WHERE project_id=? AND user_id=?",p.getId(),t.worker.getId());
                case "DELETED" -> em.remove(task);
                case "CONFIRMED" -> {var d=deliverable(em,p,"합성 확정본");var f=file(em,p,em.find(User.class,t.leader.getId()),"합성.txt",1,'a');var r=round(em,d,1,f,em.find(User.class,t.leader.getId()),"APPROVED");em.persist(DeliverableConfirmation.of(r,t.leader,NOW));task.setDeliverable(d);}
            }
        });scanner.scan();assertEquals(0,count("user_notifications",t));assertEquals(0,count("notification_email_outbox",t));
    }

    @Test void pendingCompletionIsStillUnfinishedAndRestartDoesNotReplayOldPhases(){
        var t=team();tx.executeWithoutResult(s->{var task=em.find(Task.class,t.task.getId());task.setCompletionRequestedAt(NOW);task.setCompletionRequestedBy(em.find(User.class,t.worker.getId()));});
        var tomorrow=Clock.offset(clock,Duration.ofDays(1));
        new TaskReminderScanner(tasks,assignees,members,notifications,queue,em,manager,true,tomorrow).scan();
        assertEquals(1,count("user_notifications",t));assertEquals("TASK_OVERDUE",notice(t).getType());
        var later=Clock.offset(clock,Duration.ofDays(2));new TaskReminderScanner(tasks,assignees,members,notifications,queue,em,manager,true,later).scan();
        assertEquals(1,count("user_notifications",t));
    }

    @Test void actualOutboxClaimPreflightAndCompletionReachOnlyTheFakeTransport(){
        var t=team();scanner.scan();
        when(transport.send(any(),any(),any())).thenReturn(EmailNotificationTransport.Result.ACCEPTED);
        var worker=new EmailDeliveryWorker(mail,deliveries,mock(TaskRequestEmailEligibility.class),mock(ReviewRequestEmailEligibility.class),
                authorizations,transports,"https://team.example",clock,eligibility(clock,true));
        // 이 전용 DB의 앞선 합성 대기들도 현재 허용 목록/인증으로 재확인된다. 외부 SMTP는 없다.
        String state="PENDING";
        for(int i=0;i<10 && state.equals("PENDING");i++){
            worker.poll();state=jdbc.queryForObject("SELECT status FROM notification_email_outbox WHERE project_id=?",String.class,t.project.getId());
        }
        assertEquals("SENT",state);verify(transport).send(any(),org.mockito.ArgumentMatchers.eq(t.worker.getEmail()),any());
        assertEquals(1,count("user_notifications",t));
    }

    @Test void concurrentScansUseTheSameProjectLockAndUniqueEvent(){
        var t=team();var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)){
            Callable<Void> work=()->{assertTrue(start.await(10,TimeUnit.SECONDS));scanner.publish(t.project.getId(),t.task.getId());return null;};
            var a=pool.submit(work);var b=pool.submit(work);start.countDown();a.get(20,TimeUnit.SECONDS);b.get(20,TimeUnit.SECONDS);
        }catch(Exception e){throw new AssertionError(e);}
        assertEquals(1,count("user_notifications",t));assertEquals(1,count("notification_email_outbox",t));
    }

    @Test void queueFailureRollsBackTheAppNotificationToo(){
        var t=team();EmailOutboxRepository target=AopTestUtils.getUltimateTargetObject(outbox);
        doThrow(new IllegalStateException("합성 예약 실패")).when(target).insertIgnoringDuplicate(any());
        assertThrows(IllegalStateException.class,()->scanner.publish(t.project.getId(),t.task.getId()));
        assertEquals(0,count("user_notifications",t));assertEquals(0,count("notification_email_outbox",t));
    }

    @ParameterizedTest @ValueSource(strings={"OLD_CONSENT","UNVERIFIED","OPT_OUT","ALLOWLIST"})
    void ineligibleEmailStillLeavesAnAppNotificationAndNeverBackfills(String state){
        var t=team();
        if(state.equals("OLD_CONSENT"))jdbc.update("UPDATE email_notification_preferences SET notice_version='K-41-0.5' WHERE user_id=?",t.worker.getId());
        if(state.equals("UNVERIFIED"))when(authorization.current(t.worker.getId())).thenReturn(Optional.empty());
        if(state.equals("OPT_OUT"))preferences.update(t.worker.getId(),false,TaskReminderConsentPolicy.NOTICE_VERSION,NOW);
        if(state.equals("ALLOWLIST"))mail.setRecipientAllowlist(List.of());
        scanner.scan();assertEquals(1,count("user_notifications",t));assertEquals(0,count("notification_email_outbox",t));
        preferences.update(t.worker.getId(),true,TaskReminderConsentPolicy.NOTICE_VERSION,NOW);
        jdbc.update("UPDATE email_notification_preferences SET notice_version=? WHERE user_id=?",TaskReminderConsentPolicy.NOTICE_VERSION,t.worker.getId());
        when(authorization.current(t.worker.getId())).thenReturn(Optional.of(new EmailDeliveryAuthorization.State(t.worker.getEmail(),true,NOW.minusDays(1),NOW.minusDays(1))));
        mail.setRecipientAllowlist(List.of(t.worker.getEmail()));scanner.scan();assertEquals(0,count("notification_email_outbox",t));
    }

    @ParameterizedTest @ValueSource(strings={"DONE","UNASSIGNED","DUE","ARCHIVE","OBSERVER","LEFT","CONFIRMED","OPT_OUT","OLD_CONSENT","LATE_CONSENT","DELETED","NEXT_DAY","FUNCTION_OFF","ALLOWLIST"})
    void deliveryPreflightSkipsChangedConditions(String state){
        var t=team();scanner.scan();var n=notice(t);
        assertTrue(eligibility(clock,true).currentRecipient(n).isPresent(),"변경 전에는 발송 자격이 있어야 한다");
        tx.executeWithoutResult(s->{
            var task=em.find(Task.class,t.task.getId());var p=em.find(Project.class,t.project.getId());
            switch(state){
                case "DONE" -> done(task,em.find(User.class,t.leader.getId()));
                case "UNASSIGNED" -> jdbc.update("DELETE FROM task_assignees WHERE task_id=?",task.getId());
                case "DUE" -> task.setDueDate(task.getDueDate().plusDays(1));
                case "ARCHIVE" -> {p.setArchivedAt(NOW);p.setArchivedBy(t.leader.getId());}
                case "OBSERVER" -> jdbc.update("UPDATE project_members SET role='OBSERVER' WHERE project_id=? AND user_id=?",p.getId(),t.worker.getId());
                case "LEFT" -> jdbc.update("DELETE FROM project_members WHERE project_id=? AND user_id=?",p.getId(),t.worker.getId());
                case "OPT_OUT" -> preferences.update(t.worker.getId(),false,TaskReminderConsentPolicy.NOTICE_VERSION,NOW);
                case "OLD_CONSENT" -> jdbc.update("UPDATE email_notification_preferences SET notice_version='K-41-0.5' WHERE user_id=?",t.worker.getId());
                case "LATE_CONSENT" -> {
                    jdbc.update("UPDATE email_notification_preferences SET enabled_at=? WHERE user_id=?",NOW.minusYears(20),t.worker.getId());
                    n.setCreatedAt(NOW.minusYears(10)); // enabled_at은 사건보다 앞서고, 확인 updated_at만 더 늦다.
                }
                case "DELETED" -> em.remove(task);
                case "CONFIRMED" -> {var d=deliverable(em,p,"합성 확정본");var file=file(em,p,em.find(User.class,t.leader.getId()),"합성.txt",1,'a');var r=round(em,d,1,file,em.find(User.class,t.leader.getId()),"APPROVED");em.persist(DeliverableConfirmation.of(r,t.leader,NOW));task.setDeliverable(d);}
            }
        });
        if(state.equals("ALLOWLIST"))mail.setRecipientAllowlist(List.of());
        var c=state.equals("NEXT_DAY")?Clock.offset(clock,Duration.ofDays(1)):clock;
        assertTrue(eligibility(c,!state.equals("FUNCTION_OFF")).currentRecipient(n).isEmpty(),state);
    }

    @Test void pagingDoesNotLoseTasksAtTheHundredthBoundary(){
        var t=team();tx.executeWithoutResult(s->{for(int i=0;i<100;i++)task(em.find(Project.class,t.project.getId()),em.find(User.class,t.leader.getId()),em.find(User.class,t.worker.getId()),NOW.toLocalDate());});
        scanner.scan();assertEquals(101,count("user_notifications",t));assertEquals(101,count("notification_email_outbox",t));
    }
}
