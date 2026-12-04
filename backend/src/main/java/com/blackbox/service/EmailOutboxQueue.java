package com.blackbox.service;

import com.blackbox.config.MailNotificationProperties;
import com.blackbox.entity.*;
import com.blackbox.repository.EmailOutboxRepository;
import com.blackbox.repository.ProjectMemberRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

/** 새 앱 알림 저장 직후의 예약 경계. SMTP는 호출하지 않으며 수신 주소도 대기 표에 저장하지 않는다. */
@Service
public class EmailOutboxQueue {
    private final MailNotificationProperties settings;
    private final ProjectMemberRepository members;
    private final EmailOutboxRepository outbox;
    private final ObjectProvider<EmailDeliveryAuthorization> authorizations;
    private final EmailNotificationPreferenceStore preferences;
    private final boolean taskRemindersEnabled;

    public EmailOutboxQueue(MailNotificationProperties settings, ProjectMemberRepository members, EmailOutboxRepository outbox,
            ObjectProvider<EmailDeliveryAuthorization> authorizations) {
        this(settings,members,outbox,authorizations,null,false);
    }

    @Autowired
    public EmailOutboxQueue(MailNotificationProperties settings, ProjectMemberRepository members, EmailOutboxRepository outbox,
            ObjectProvider<EmailDeliveryAuthorization> authorizations, EmailNotificationPreferenceStore preferences,
            @Value("${app.task-reminders.enabled:false}") boolean taskRemindersEnabled) {
        this.settings = settings; this.members = members; this.outbox = outbox;
        this.authorizations = authorizations;
        this.preferences=preferences;this.taskRemindersEnabled=taskRemindersEnabled;
    }

    /** 호출자가 업무 잠금 안에서 현재 담당자를 확인한다. 새 앱 알림과 같은 트랜잭션에서만 예약한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void taskReminder(TaskReminderSchedule.Event event, Task task, User recipient, OffsetDateTime at) {
        if (!taskRemindersEnabled || !configured()) return;
        if (!event.taskId().equals(task.getId()) || !event.dueDate().equals(task.getDueDate()))
            throw new IllegalArgumentException("마감 사건과 현재 업무가 다릅니다.");
        if (!TaskReminderConsentPolicy.allowsNewEvent(taskRemindersEnabled,
                preferences.find(recipient.getId()).orElseGet(EmailNotificationPreferenceStore.Preference::off),at)) return;
        var authorization=authorizations.getIfAvailable();
        if (authorization==null || recipient.getEmail()==null || authorization.current(recipient.getId())
                .filter(state->state.permits(at,recipient.getEmail().strip())).isEmpty()) return;
        var member=members.findByProjectAndUser(task.getProject(),recipient).orElse(null);
        if (member==null || !ProjectAccessChecker.canContribute(member)
                || !new EmailNotificationPolicy(settings.isEnabled(),settings.getRecipientAllowlist()).allowsAddress(recipient.getEmail())) return;
        var n=new UserNotification();n.setProjectId(task.getProject().getId());n.setRecipientId(recipient.getId());
        n.setActorName("Team Blackbox");n.setType(event.kind().name());n.setEventKey(event.key());
        n.setTaskId(task.getId());n.setTaskTitle(task.getTitle());n.setCreatedAt(at);
        outbox.insertIgnoringDuplicate(n);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void task(String type, String key, Task task, User actor, User recipient, OffsetDateTime at) {
        if (!"TASK_COMPLETION_REQUESTED".equals(type) || !configured()) return;
        UserNotification snapshot = snapshot(type, key, task.getProject(), actor, recipient, task.getTitle(), at);
        snapshot.setTaskId(task.getId());
        enqueue(snapshot, task.getProject(), recipient);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void review(String type, String key, ReviewRound review, User actor, User recipient, OffsetDateTime at) {
        if (!"REVIEW_REQUESTED".equals(type) || !configured()) return;
        UserNotification snapshot = snapshot(type, key, review.getProject(), actor, recipient, review.getDeliverable().getTitle(), at);
        snapshot.setDeliverableId(review.getDeliverable().getId()); snapshot.setReviewId(review.getId());
        enqueue(snapshot, review.getProject(), recipient);
    }

    private boolean configured() { return settings.isEnabled() && !settings.getRecipientAllowlist().isEmpty(); }

    private void enqueue(UserNotification snapshot, Project project, User recipient) {
        var authorization = authorizations.getIfAvailable();
        if (recipient.getEmail() == null || recipient.getEmail().isBlank()) return;
        // 실제 인증/수신 설정 조회가 없거나 미인증이면, 앱 알림만 남기고 메일은 예약하지 않는다.
        if (authorization == null || authorization.current(recipient.getId())
                .filter(state -> state.permits(snapshot.getCreatedAt(), recipient.getEmail().strip())).isEmpty()) return;
        ProjectMember current = members.findByProjectAndUser(project, recipient).orElse(null);
        var policy = new EmailNotificationPolicy(settings.isEnabled(), settings.getRecipientAllowlist());
        if (policy.permits(project.getId(), snapshot, current)) outbox.insertIgnoringDuplicate(snapshot);
    }

    private UserNotification snapshot(String type, String key, Project project, User actor, User recipient, String title, OffsetDateTime at) {
        UserNotification snapshot = new UserNotification(); snapshot.setProjectId(project.getId());
        snapshot.setActorId(actor.getId()); snapshot.setActorName(actor.getName()); snapshot.setRecipientId(recipient.getId());
        snapshot.setType(type); snapshot.setEventKey(key); snapshot.setTaskTitle(title); snapshot.setCreatedAt(at);
        return snapshot;
    }
}
