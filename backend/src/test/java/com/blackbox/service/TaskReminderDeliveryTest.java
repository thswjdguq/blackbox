package com.blackbox.service;

import com.blackbox.config.MailNotificationProperties;
import com.blackbox.entity.UserNotification;
import com.blackbox.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import java.net.URI;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static com.blackbox.repository.EmailDeliveryRepository.Completion.*;
import static com.blackbox.repository.EmailDeliveryRepository.Failure.*;

class TaskReminderDeliveryTest {
    final OffsetDateTime now=OffsetDateTime.parse("2026-12-04T03:00:00Z");
    final UUID taskId=UUID.randomUUID(),projectId=UUID.randomUUID(),recipientId=UUID.randomUUID();
    final Clock clock=Clock.fixed(now.toInstant(),ZoneOffset.UTC);
    final String address="synthetic@example.test";

    UserNotification notice(String type) {
        var n=new UserNotification();n.setProjectId(projectId);n.setRecipientId(recipientId);n.setTaskId(taskId);
        n.setActorName("Team Blackbox");n.setTaskTitle("합성 자료 정리");n.setType(type);n.setCreatedAt(now);
        n.setEventKey(type+":"+taskId+":2026-12-04");return n;
    }

    @Test void dueTypesShareTheSnapshotDateSentenceAndUseADifferentFooter() {
        for (var kind:TaskReminderSchedule.Kind.values()) {
            var n=notice(kind.name());var p=new NotificationPresentationFactory().create(n);
            var content=new EmailNotificationComposer(URI.create("https://team.example")).compose(n);
            assertTrue(p.message().contains("2026-12-04"));assertTrue(content.text().startsWith(p.message()));
            assertTrue(content.text().contains("업무 기한 안내이며"));assertFalse(content.text().contains("확인 요청 안내이며"));
            assertEquals("/projects/"+projectId+"/board?task="+taskId,p.path());
            assertNotEquals("새 소식",p.label());
        }
    }

    @Test void malformedKeysAndMixedShapesNeverBecomeSendableMail() {
        var composer=new EmailNotificationComposer(URI.create("https://team.example"));
        for (String key:List.of("bad","TASK_DUE_TODAY:"+UUID.randomUUID()+":2026-12-04","TASK_OVERDUE:"+taskId+":2026-12-04")) {
            var n=notice("TASK_DUE_TODAY");n.setEventKey(key);
            assertThrows(IllegalArgumentException.class,()->composer.compose(n));
            assertNull(new NotificationPresentationFactory().create(n).path());
        }
        var n=notice("TASK_DUE_TODAY");n.setActorId(UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,()->composer.compose(n));
        n.setActorId(null);n.setReviewId(UUID.randomUUID());assertThrows(IllegalArgumentException.class,()->composer.compose(n));
    }

    class Worker {
        final MailNotificationProperties mail=new MailNotificationProperties();
        final EmailDeliveryRepository repo=mock(EmailDeliveryRepository.class);
        final TaskReminderEmailEligibility eligibility=mock(TaskReminderEmailEligibility.class);
        final EmailDeliveryAuthorization authorization=mock(EmailDeliveryAuthorization.class);
        final EmailNotificationTransport transport=mock(EmailNotificationTransport.class);
        @SuppressWarnings("unchecked") final ObjectProvider<EmailDeliveryAuthorization> auth=mock(ObjectProvider.class);
        @SuppressWarnings("unchecked") final ObjectProvider<EmailNotificationTransport> smtp=mock(ObjectProvider.class);
        final EmailDeliveryWorker worker;
        EmailDeliveryLease lease;
        Worker(String key) {
            mail.setEnabled(true);mail.setRecipientAllowlist(List.of(address));
            when(auth.getIfAvailable()).thenReturn(authorization);when(smtp.getIfAvailable()).thenReturn(transport);
            when(authorization.current(recipientId)).thenReturn(Optional.of(new EmailDeliveryAuthorization.State(address,true,now.minusDays(1),now.minusDays(1))));
            when(eligibility.currentRecipient(any())).thenReturn(Optional.of(address));
            when(transport.send(any(),any(),any())).thenReturn(EmailNotificationTransport.Result.ACCEPTED);
            lease=new EmailDeliveryLease(UUID.randomUUID(),projectId,recipientId,null,"Team Blackbox","TASK_DUE_TODAY",key,
                    taskId,null,null,"합성 업무",now,now,1);
            when(repo.claim(eq(1),any())).thenAnswer(i->{var result=lease;lease=null;return result==null?List.of():List.of(result);});
            worker=new EmailDeliveryWorker(mail,repo,mock(TaskRequestEmailEligibility.class),mock(ReviewRequestEmailEligibility.class),auth,smtp,"https://team.example",clock,eligibility);
        }
    }

    @Test void workerSendsOnlyAfterTwoCurrentEligibilityReads() {
        var w=new Worker(notice("TASK_DUE_TODAY").getEventKey());var lease=w.lease;w.worker.poll();
        verify(w.eligibility,times(2)).currentRecipient(any());verify(w.transport).send(eq(lease.id()),eq(address),any());
        verify(w.repo).complete(eq(lease),eq(SENT),isNull(),any());
    }

    @Test void eligibilityChangedDuringPreparationSkipsWithoutSmtp() {
        var w=new Worker(notice("TASK_DUE_TODAY").getEventKey());var lease=w.lease;
        when(w.eligibility.currentRecipient(any())).thenReturn(Optional.of(address),Optional.empty());
        w.worker.poll();verifyNoInteractions(w.transport);verify(w.repo).complete(eq(lease),eq(SKIPPED),eq(CONDITION_CHANGED),any());
    }

    @Test void corruptStoredKeyIsPermanentRatherThanAChangedCondition() {
        var w=new Worker("broken");var lease=w.lease;w.worker.poll();
        verifyNoInteractions(w.eligibility,w.transport);verify(w.repo).complete(eq(lease),eq(FAILED),eq(PERMANENT_FAILURE),any());
    }

    @Test void unverifiedOrWithdrawnAuthorizationNeverReachesSmtp() {
        for (boolean revokedDuringRead:List.of(false,true)) {
            var w=new Worker(notice("TASK_DUE_TODAY").getEventKey());var lease=w.lease;
            if (revokedDuringRead) when(w.authorization.current(recipientId)).thenReturn(
                    Optional.of(new EmailDeliveryAuthorization.State(address,true,now.minusDays(1),now.minusDays(1))),Optional.empty());
            else when(w.authorization.current(recipientId)).thenReturn(Optional.empty());
            w.worker.poll();verifyNoInteractions(w.transport);verify(w.repo).complete(eq(lease),eq(SKIPPED),eq(CONDITION_CHANGED),any());
        }
    }
}
