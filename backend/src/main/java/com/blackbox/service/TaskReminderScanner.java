package com.blackbox.service;

import com.blackbox.entity.*;
import com.blackbox.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.LoggerFactory;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 후보는 제한해서 읽고, 현재 상태 재확인과 앱/메일 예약은 업무별 짧은 트랜잭션에서 한다. */
@Service
public class TaskReminderScanner {
    static final int PAGE_SIZE=100;
    private final TaskRepository tasks;
    private final TaskAssigneeRepository assignees;
    private final ProjectMemberRepository members;
    private final UserNotificationRepository notifications;
    private final EmailOutboxQueue queue;
    private final EntityManager em;
    private final boolean enabled;
    private final Clock clock;
    private final TaskReminderSchedule schedule;
    private final TransactionTemplate writes;

    @Autowired
    public TaskReminderScanner(TaskRepository tasks, TaskAssigneeRepository assignees, ProjectMemberRepository members,
            UserNotificationRepository notifications, EmailOutboxQueue queue, EntityManager em, PlatformTransactionManager tx,
            @Value("${app.task-reminders.enabled:false}") boolean enabled) {
        this(tasks,assignees,members,notifications,queue,em,tx,enabled,Clock.systemUTC());
    }

    TaskReminderScanner(TaskRepository tasks, TaskAssigneeRepository assignees, ProjectMemberRepository members,
            UserNotificationRepository notifications, EmailOutboxQueue queue, EntityManager em, PlatformTransactionManager tx,
            boolean enabled, Clock clock) {
        this.tasks=tasks;this.assignees=assignees;this.members=members;this.notifications=notifications;this.queue=queue;
        this.em=em;this.enabled=enabled;this.clock=clock;this.schedule=new TaskReminderSchedule(clock);
        writes=new TransactionTemplate(tx);writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(initialDelay=60_000,fixedDelay=60_000)
    public void scan() {
        if (!enabled) return;
        LocalDate today=clock.instant().atZone(TaskReminderSchedule.ZONE).toLocalDate();
        if (schedule.current(new UUID(0,0),today).isEmpty()) return;
        UUID after=null;
        while (true) {
            // 오늘 단계가 저장되지 않은 현재 담당자가 있는 업무만 잠근다. 잠금 뒤 재확인은 그대로 유지한다.
            var page=tasks.reminderCandidates(today,after,PAGE_SIZE);
            if (page.isEmpty()) return;
            for (var candidate:page) {
                try { publish(candidate.getProjectId(),candidate.getId()); }
                catch (RuntimeException error) {
                    // 한 업무의 장애가 다음 후보를 막지 않는다. 주소·본문·SQL 원문은 로그에 넣지 않는다.
                    LoggerFactory.getLogger(TaskReminderScanner.class).warn("TASK_REMINDER_FAILED task={} error={}",candidate.getId(),error.getClass().getSimpleName());
                }
            }
            after=page.getLast().getId();
            if (page.size()<PAGE_SIZE) return;
        }
    }

    /** 스캔과 재처리가 공유하는 단일 저장 경계. 실패는 호출자에게 전파해 함께 롤백한다. */
    void publish(UUID projectId,UUID taskId) {
        if (!enabled) return;
        writes.executeWithoutResult(s->{
            var project=em.find(Project.class,projectId,LockModeType.PESSIMISTIC_WRITE);
            if (project==null) return;
            em.refresh(project);
            if (project.isArchived()) return;
            var task=tasks.findByIdAndProject(taskId,project).orElse(null);
            if (task==null) return;
            var deliverable=task.getDeliverable();
            if (deliverable!=null) {
                em.lock(deliverable,LockModeType.PESSIMISTIC_WRITE);
                if (em.find(DeliverableConfirmation.class,deliverable.getId())!=null) return;
            }
            em.refresh(task,LockModeType.PESSIMISTIC_WRITE);
            if ("DONE".equals(task.getStatus())) return;
            var event=schedule.current(task.getId(),task.getDueDate());
            if (event.isEmpty()) return;
            var current=new HashSet<UUID>();
            members.findByProject(project).stream().filter(ProjectAccessChecker::canContribute).forEach(m->current.add(m.getUser().getId()));
            var seen=new HashSet<UUID>();
            var at=OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
            for (var assignment:assignees.findByTask(task)) {
                var recipient=assignment.getUser();
                if (!current.contains(recipient.getId()) || !seen.add(recipient.getId())) continue;
                var value=event.get();
                int inserted=notifications.insertIgnoringDuplicate(projectId,recipient.getId(),null,"Team Blackbox",value.kind().name(),
                        value.key(),taskId,task.getTitle(),null,null,null,null,at);
                if (inserted==1) queue.taskReminder(value,task,recipient,at);
            }
        });
    }
}
