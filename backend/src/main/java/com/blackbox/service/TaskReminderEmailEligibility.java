package com.blackbox.service;

import com.blackbox.config.MailNotificationProperties;
import com.blackbox.entity.*;
import com.blackbox.repository.*;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Clock;
import java.util.*;

/** 마감 메일 발송 직전의 현재 상태만 읽는다. SMTP·알림 생성은 하지 않는다. */
@Service
public class TaskReminderEmailEligibility {
    private final MailNotificationProperties mail;
    private final EntityManager em;
    private final TaskAssigneeRepository assignees;
    private final ProjectMemberRepository members;
    private final EmailNotificationPreferenceStore preferences;
    private final boolean enabled;
    private final TaskReminderSchedule schedule;
    private final TransactionTemplate reads;

    @Autowired
    public TaskReminderEmailEligibility(MailNotificationProperties mail, EntityManager em, TaskAssigneeRepository assignees,
            ProjectMemberRepository members, EmailNotificationPreferenceStore preferences, PlatformTransactionManager tx,
            @Value("${app.task-reminders.enabled:false}") boolean enabled) {
        this(mail,em,assignees,members,preferences,tx,enabled,Clock.systemUTC());
    }

    TaskReminderEmailEligibility(MailNotificationProperties mail, EntityManager em, TaskAssigneeRepository assignees,
            ProjectMemberRepository members, EmailNotificationPreferenceStore preferences, PlatformTransactionManager tx,
            boolean enabled, Clock clock) {
        this.mail=mail;this.em=em;this.assignees=assignees;this.members=members;this.preferences=preferences;
        this.enabled=enabled;this.schedule=new TaskReminderSchedule(clock);
        reads=new TransactionTemplate(tx);reads.setReadOnly(true);reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 불량 내부 키/대상은 영구 오류다. 자격 변경에 의한 SKIPPED와 구분한다. */
    public static TaskReminderSchedule.Event event(UserNotification n) {
        if (n==null || n.getProjectId()==null || n.getRecipientId()==null || n.getTaskId()==null
                || n.getActorId()!=null || n.getDeliverableId()!=null || n.getReviewId()!=null
                || n.getMessageId()!=null || n.getCommentId()!=null || n.getFileId()!=null)
            throw new IllegalArgumentException("마감 메일 대상이 올바르지 않습니다.");
        var event=TaskReminderSchedule.Event.parse(n.getEventKey());
        if (!event.kind().name().equals(n.getType()) || !event.taskId().equals(n.getTaskId()))
            throw new IllegalArgumentException("마감 메일 키와 대상이 다릅니다.");
        return event;
    }

    public Optional<String> currentRecipient(UserNotification n) {
        var event=event(n);
        if (!enabled || !mail.isEnabled() || mail.getRecipientAllowlist().isEmpty()) return Optional.empty();
        return reads.execute(s->{
            var project=em.find(Project.class,n.getProjectId());
            var task=em.find(Task.class,n.getTaskId());
            var user=em.find(User.class,n.getRecipientId());
            if (project==null || project.isArchived() || task==null || user==null
                    || !task.getProject().getId().equals(project.getId()) || "DONE".equals(task.getStatus())
                    || !schedule.isCurrent(event,task.getId(),task.getDueDate())
                    || task.getDeliverable()!=null && em.find(DeliverableConfirmation.class,task.getDeliverable().getId())!=null)
                return Optional.empty();
            var member=members.findByProjectAndUser(project,user).orElse(null);
            if (member==null || !ProjectAccessChecker.canContribute(member)
                    || assignees.findByTask(task).stream().noneMatch(a->a.getUser().getId().equals(user.getId()))
                    || !new EmailNotificationPolicy(mail.isEnabled(),mail.getRecipientAllowlist()).allowsAddress(user.getEmail())
                    || !TaskReminderConsentPolicy.allowsNewEvent(enabled,preferences.find(user.getId()).orElseGet(EmailNotificationPreferenceStore.Preference::off),n.getCreatedAt()))
                return Optional.empty();
            return Optional.of(user.getEmail().strip());
        });
    }
}
