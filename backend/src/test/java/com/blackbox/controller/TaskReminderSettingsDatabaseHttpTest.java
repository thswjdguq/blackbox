package com.blackbox.controller;

import com.blackbox.entity.User;
import com.blackbox.scheduler.ScoreScheduler;
import com.blackbox.security.JwtService;
import com.blackbox.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.blackbox.repository.ReviewFixtures.user;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 실제 JWT·서비스·V40 저장·트리거·JSON 응답. SMTP는 대역이며 메일을 보내지 않는다. */
@SpringBootTest(properties = {"app.task-reminders.enabled=true", "app.mail.enabled=false",
        "spring.datasource.hikari.minimum-idle=0", "spring.datasource.hikari.maximum-pool-size=4"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class TaskReminderSettingsDatabaseHttpTest {
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EmailNotificationPreferenceStore store;
    @MockitoBean ScoreScheduler scheduler;
    @MockitoBean EmailNotificationTransport transport;
    User account;
    final String path = "/api/notifications/email-settings";

    @BeforeEach void prepare() {
        account = new TransactionTemplate(transactions).execute(status -> {
            var value = user(em, "합성 마감 메일 동의"); em.flush(); return value;
        });
    }

    @Test void explicitConfirmationPersistsTheScopeAndNoOpPreservesItsTime() throws Exception {
        put("{\"enabled\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.taskRemindersEnabled").value(true))
                .andExpect(jsonPath("$.taskReminderConsentRequired").value(true));
        var first = store.find(account.getId()).orElseThrow();
        assertEquals(EmailNotificationSettingsService.NOTICE_VERSION, first.noticeVersion());
        put("{\"enabled\":true,\"acceptTaskReminders\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.taskReminderConsentRequired").value(false))
                .andExpect(jsonPath("$.verificationRequired").value(true));
        var confirmed = store.find(account.getId()).orElseThrow();
        assertEquals(first.enabledAt(), confirmed.enabledAt());
        assertEquals(TaskReminderConsentPolicy.NOTICE_VERSION, confirmed.noticeVersion());
        put("{\"enabled\":true,\"acceptTaskReminders\":true}").andExpect(status().isOk());
        mvc.perform(get(path).header("Authorization", bearer())).andExpect(status().isOk());
        assertEquals(confirmed, store.find(account.getId()).orElseThrow());
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, confirmed, first.updatedAt()));
        verifyNoInteractions(transport);
    }

    @Test void offAndOnWithoutTheNewInputPreserveTheExpandedNotice() throws Exception {
        put("{\"enabled\":true,\"acceptTaskReminders\":true}").andExpect(status().isOk());
        var first = store.find(account.getId()).orElseThrow();
        put("{\"enabled\":false}").andExpect(status().isOk());
        put("{\"enabled\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.taskReminderConsentRequired").value(false));
        var current = store.find(account.getId()).orElseThrow();
        assertEquals(TaskReminderConsentPolicy.NOTICE_VERSION, current.noticeVersion());
        assertTrue(current.enabledAt().isAfter(first.enabledAt()));
        assertFalse(TaskReminderConsentPolicy.allowsNewEvent(true, current, first.updatedAt()));
        verifyNoInteractions(transport);
    }

    @Test void disabledMailErrorDoesNotCreateASetting() throws Exception {
        put("{\"enabled\":false,\"acceptTaskReminders\":true}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TASK_REMINDERS_CONSENT_REQUIRES_ENABLED"));
        assertTrue(store.find(account.getId()).isEmpty()); verifyNoInteractions(transport);
    }

    @Test void userIdInThePayloadCannotConfirmAnotherAccountsScope() throws Exception {
        User other = new TransactionTemplate(transactions).execute(status -> {
            var value = user(em, "합성 다른 수신자"); em.flush(); return value;
        });
        put("{\"enabled\":true,\"acceptTaskReminders\":true,\"userId\":\"" + other.getId() + "\"}")
                .andExpect(status().isOk());
        assertEquals(TaskReminderConsentPolicy.NOTICE_VERSION, store.find(account.getId()).orElseThrow().noticeVersion());
        assertTrue(store.find(other.getId()).isEmpty()); verifyNoInteractions(transport);
    }

    @Test void invalidConsentAndMissingAuthenticationNeverPersist() throws Exception {
        put("{\"enabled\":true,\"acceptTaskReminders\":\"true\"}").andExpect(status().isBadRequest());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                .contentType("application/json").content("{\"enabled\":true,\"acceptTaskReminders\":true}"))
                .andExpect(status().isUnauthorized());
        assertTrue(store.find(account.getId()).isEmpty()); verifyNoInteractions(transport);
    }

    private org.springframework.test.web.servlet.ResultActions put(String body) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                .header("Authorization", bearer()).contentType("application/json").content(body));
    }
    private String bearer() { return "Bearer " + jwt.generateAccessToken(account.getEmail()); }
}
