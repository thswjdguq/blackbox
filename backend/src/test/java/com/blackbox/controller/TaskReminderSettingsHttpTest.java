package com.blackbox.controller;

import com.blackbox.entity.User;
import com.blackbox.exception.GlobalExceptionHandler;
import com.blackbox.service.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 실제 MVC/JSON/오류 직렬화이며 저장과 인증 조회는 대역이다. */
class TaskReminderSettingsHttpTest {
    final String path = "/api/notifications/email-settings";
    final EmailNotificationPreferenceStore store = mock(EmailNotificationPreferenceStore.class);
    final EmailNotificationVerificationReader reader = mock(EmailNotificationVerificationReader.class);
    final User user = new User();
    MockMvc mvc;

    @BeforeEach void prepare() {
        user.setId(UUID.randomUUID());
        var at = OffsetDateTime.parse("2026-11-30T01:00:00Z");
        var old = new EmailNotificationPreferenceStore.Preference(true, EmailNotificationSettingsService.NOTICE_VERSION, at, null, at);
        when(reader.current(user.getId())).thenReturn(Optional.of(new EmailNotificationVerificationReader.Status(
                "synthetic@example.test", null, true, null)));
        when(store.find(user.getId())).thenReturn(Optional.of(old));
        when(store.update(eq(user.getId()), anyBoolean(), anyString(), any())).thenReturn(old);
        when(store.updateWithNoticeConfirmation(eq(user.getId()), eq(true), anyString(), any(), eq(true)))
                .thenReturn(new EmailNotificationPreferenceStore.Preference(true, TaskReminderConsentPolicy.NOTICE_VERSION,
                        at, null, at.plusDays(1)));
        mvc = mvc(true);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void getReturnsBothFlagsAndDoesNotExposeTheAccountAddress() throws Exception {
        var response = mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.taskRemindersEnabled").value(true))
                .andExpect(jsonPath("$.taskReminderConsentRequired").value(true)).andReturn().getResponse();
        assertFalse(response.getContentAsString().contains("synthetic@example.test"));
        verify(store).find(user.getId()); verifyNoMoreInteractions(store);
    }

    @Test void onlyBooleanTrueSelectsTheExpandedConsent() throws Exception {
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true,\"acceptTaskReminders\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.taskReminderConsentRequired").value(false));
        verify(store).updateWithNoticeConfirmation(eq(user.getId()), eq(true), eq(TaskReminderConsentPolicy.NOTICE_VERSION), any(), eq(true));
    }

    @Test void omittedNullAndFalseUseTheLegacyScope() throws Exception {
        for (String extra : List.of("", ",\"acceptTaskReminders\":null", ",\"acceptTaskReminders\":false"))
            mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true" + extra + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.taskReminderConsentRequired").value(true));
        verify(store, times(3)).update(eq(user.getId()), eq(true), eq(EmailNotificationSettingsService.NOTICE_VERSION), any());
        verify(store, never()).updateWithNoticeConfirmation(any(), anyBoolean(), anyString(), any(), anyBoolean());
    }

    @Test void stringsNumbersObjectsAndArraysAreNotBooleanConsent() throws Exception {
        for (String value : List.of("\"true\"", "\"false\"", "1", "0", "{}", "[]"))
            mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"enabled\":true,\"acceptTaskReminders\":" + value + "}"))
                    .andExpect(status().isBadRequest());
        verifyNoInteractions(store, reader);
    }

    @Test void unavailableErrorHasTheCodeAndDetailConsumedByC() throws Exception {
        mvc = mvc(false);
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true,\"acceptTaskReminders\":true}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("TASK_REMINDERS_UNAVAILABLE"))
                .andExpect(jsonPath("$.detail").value("현재 담당 업무 마감 안내를 사용할 수 없습니다."));
        verifyNoInteractions(store);
    }

    @Test void disabledMailErrorHasTheOtherContractCode() throws Exception {
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false,\"acceptTaskReminders\":true}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("TASK_REMINDERS_CONSENT_REQUIRES_ENABLED"));
        verifyNoInteractions(store);
    }

    @Test void consentDoesNotBypassAuthentication() throws Exception {
        SecurityContextHolder.clearContext();
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true,\"acceptTaskReminders\":true}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(store, reader);
    }

    private MockMvc mvc(boolean feature) {
        return MockMvcBuilders.standaloneSetup(new EmailNotificationSettingsController(
                new EmailNotificationSettingsService(store, reader, feature)))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }
}
