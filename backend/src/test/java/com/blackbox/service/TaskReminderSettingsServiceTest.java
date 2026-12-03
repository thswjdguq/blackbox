package com.blackbox.service;

import com.blackbox.exception.CodedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TaskReminderSettingsServiceTest {
    final UUID id = UUID.randomUUID();
    final EmailNotificationPreferenceStore store = mock(EmailNotificationPreferenceStore.class);
    final EmailNotificationVerificationReader reader = mock(EmailNotificationVerificationReader.class);
    final Clock clock = Clock.fixed(Instant.parse("2026-12-03T01:00:00Z"), ZoneOffset.UTC);
    final OffsetDateTime before = OffsetDateTime.parse("2026-11-30T01:00:00Z");
    final EmailNotificationPreferenceStore.Preference old = new EmailNotificationPreferenceStore.Preference(
            true, EmailNotificationSettingsService.NOTICE_VERSION, before, null, before);

    @BeforeEach void prepare() {
        when(reader.current(id)).thenReturn(Optional.of(new EmailNotificationVerificationReader.Status(
                "synthetic@example.test", null, false, "합성 서버 안내")));
        when(store.find(id)).thenReturn(Optional.of(old));
    }

    @Test void readingAnExistingPreferenceDoesNotExpandConsent() {
        var view = service(true).get(id);
        assertTrue(view.taskRemindersEnabled()); assertTrue(view.taskReminderConsentRequired());
        assertTrue(view.verificationRequired()); assertEquals(before, view.updatedAt());
        verify(store).find(id); verifyNoMoreInteractions(store);
    }

    @Test void featureOffDoesNotClaimTheExpandedScopeOrRenewTheRecord() {
        var view = service(false).get(id);
        assertFalse(view.taskRemindersEnabled()); assertFalse(view.taskReminderConsentRequired());
        assertEquals(before, view.updatedAt()); verify(store).find(id); verifyNoMoreInteractions(store);
    }

    @Test void aLegacyPutDoesNotConfirmTheAdditionalScope() {
        when(store.update(eq(id), eq(true), eq(EmailNotificationSettingsService.NOTICE_VERSION), any())).thenReturn(old);
        var view = service(true).update(id, true);
        assertTrue(view.taskReminderConsentRequired());
        verify(store, never()).updateWithNoticeConfirmation(any(), anyBoolean(), anyString(), any(), anyBoolean());
    }

    @Test void explicitConsentUsesTheNewVersionAndTheStoredResponse() {
        var confirmed = new EmailNotificationPreferenceStore.Preference(true, TaskReminderConsentPolicy.NOTICE_VERSION,
                before, null, OffsetDateTime.now(clock));
        when(store.updateWithNoticeConfirmation(id, true, TaskReminderConsentPolicy.NOTICE_VERSION,
                OffsetDateTime.now(clock), true)).thenReturn(confirmed);
        var view = service(true).update(id, true, true);
        assertTrue(view.enabled()); assertFalse(view.taskReminderConsentRequired());
        assertEquals(confirmed.updatedAt(), view.updatedAt());
        verify(store, never()).update(any(), anyBoolean(), anyString(), any());
    }

    @Test void unavailableFeatureWinsWhenBothInputConditionsFail() {
        var ex = assertThrows(CodedException.class, () -> service(false).update(id, false, true));
        assertEquals("TASK_REMINDERS_UNAVAILABLE", ex.getCode()); assertEquals(400, ex.getStatus().value());
        verifyNoInteractions(store);
    }

    @Test void cannotConfirmWhileDisablingMail() {
        var ex = assertThrows(CodedException.class, () -> service(true).update(id, false, true));
        assertEquals("TASK_REMINDERS_CONSENT_REQUIRES_ENABLED", ex.getCode());
        verifyNoInteractions(store);
    }

    @Test void noPreferenceDoesNotInventAnExpandedConsent() {
        when(store.find(id)).thenReturn(Optional.empty());
        var view = service(true).get(id);
        assertFalse(view.enabled()); assertFalse(view.taskReminderConsentRequired()); assertNull(view.updatedAt());
    }

    private EmailNotificationSettingsService service(boolean feature) {
        return new EmailNotificationSettingsService(store, reader, clock, feature);
    }
}
