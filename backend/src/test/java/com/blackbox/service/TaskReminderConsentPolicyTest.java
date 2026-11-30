package com.blackbox.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.*;

class TaskReminderConsentPolicyTest {
    private static final OffsetDateTime ENABLED = OffsetDateTime.parse("2026-11-23T01:00:00Z");
    private static final OffsetDateTime CONFIRMED = OffsetDateTime.parse("2026-11-30T06:00:00Z");

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"K-41-0.5", "K-42-0.1", "K-42-0.3", "unknown"})
    void previousOrUnknownNoticeDoesNotExpandExistingConsent(String version) {
        var preference = preference(true, version, ENABLED, ENABLED);
        assertTrue(TaskReminderConsentPolicy.requiresConfirmation(true, preference));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, preference, CONFIRMED.plusSeconds(1)));
    }

    @Test void featureOffDoesNotRequestOrAllowExpandedConsent() {
        var confirmed = confirmed();
        assertFalse(TaskReminderConsentPolicy.requiresConfirmation(false, confirmed));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(false, confirmed, CONFIRMED.plusSeconds(1)));
        assertFalse(TaskReminderConsentPolicy.requiresConfirmation(false,
                preference(true, "K-41-0.5", ENABLED, ENABLED)));
    }

    @Test void missingOrDisabledPreferenceDoesNotSend() {
        assertFalse(TaskReminderConsentPolicy.requiresConfirmation(true, null));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, null, CONFIRMED));
        var disabled = preference(false, TaskReminderConsentPolicy.NOTICE_VERSION, ENABLED, CONFIRMED);
        assertFalse(TaskReminderConsentPolicy.requiresConfirmation(true, disabled));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, disabled, CONFIRMED.plusDays(1)));
    }

    @Test void explicitConfirmationAllowsOnlyEventsAtOrAfterConfirmation() {
        var preference = confirmed();
        assertFalse(TaskReminderConsentPolicy.requiresConfirmation(true, preference));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, preference, CONFIRMED.minusNanos(1_000)));
        assertTrue(TaskReminderConsentPolicy.allowsNewEvent(true, preference, CONFIRMED));
        assertTrue(TaskReminderConsentPolicy.allowsNewEvent(true, preference, CONFIRMED.plusNanos(1_000)));
        assertEquals(ENABLED, preference.enabledAt(), "확대 범위 확인으로 최초 수신 동의 시각을 바꾸지 않는다");
    }

    @Test void timezoneNotationDoesNotChangeConsentBoundary() {
        assertTrue(TaskReminderConsentPolicy.allowsNewEvent(true, confirmed(),
                OffsetDateTime.parse("2026-11-30T15:00:00+09:00")));
    }

    @Test void unavailableTimestampsFailClosed() {
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, confirmed(), null));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true,
                preference(true, TaskReminderConsentPolicy.NOTICE_VERSION, null, CONFIRMED), CONFIRMED));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true,
                preference(true, TaskReminderConsentPolicy.NOTICE_VERSION, ENABLED, null), CONFIRMED));
    }

    @Test void turningFeatureBackOnDoesNotReplayPastEvents() {
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(false, confirmed(), CONFIRMED.plusSeconds(1)));
        assertTrue(TaskReminderConsentPolicy.allowsNewEvent(true, confirmed(), CONFIRMED.plusSeconds(1)));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, confirmed(), ENABLED.plusDays(1)));
    }

    @Test void reenabledAccountCannotReceiveEventsBeforeReenable() {
        var reenabled = preference(true, TaskReminderConsentPolicy.NOTICE_VERSION,
                CONFIRMED.plusDays(1), CONFIRMED.plusDays(1));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, reenabled, CONFIRMED.plusSeconds(1)));
        assertTrue(TaskReminderConsentPolicy.allowsNewEvent(true, reenabled, CONFIRMED.plusDays(1)));
    }

    private static EmailNotificationPreferenceStore.Preference confirmed() {
        return preference(true, TaskReminderConsentPolicy.NOTICE_VERSION, ENABLED, CONFIRMED);
    }

    private static EmailNotificationPreferenceStore.Preference preference(boolean enabled, String version,
            OffsetDateTime enabledAt, OffsetDateTime updatedAt) {
        return new EmailNotificationPreferenceStore.Preference(enabled, version, enabledAt, null, updatedAt);
    }
}
