package com.blackbox.service;

import java.time.OffsetDateTime;

/** K-42 0.2 제안의 확대 범위 확인. 기존 메일의 인증·권한·동의 검사를 대신하지 않는다. */
public final class TaskReminderConsentPolicy {
    public static final String NOTICE_VERSION = "K-42-0.2";

    private TaskReminderConsentPolicy() {}

    public static boolean requiresConfirmation(boolean featureEnabled,
            EmailNotificationPreferenceStore.Preference preference) {
        return featureEnabled && preference != null && preference.enabled()
                && !NOTICE_VERSION.equals(preference.noticeVersion());
    }

    /** 확대 동의 이전의 사건은 설정을 다시 읽더라도 발송 대상으로 소급하지 않는다. */
    public static boolean allowsNewEvent(boolean featureEnabled,
            EmailNotificationPreferenceStore.Preference preference, OffsetDateTime eventAt) {
        if (!featureEnabled || preference == null || !preference.enabled()
                || !NOTICE_VERSION.equals(preference.noticeVersion()) || eventAt == null
                || preference.enabledAt() == null || preference.updatedAt() == null) return false;
        return !preference.enabledAt().isAfter(eventAt) && !preference.updatedAt().isAfter(eventAt);
    }
}
