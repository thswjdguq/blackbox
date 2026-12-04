package com.blackbox.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.OffsetDateTime;
import java.util.UUID;

import static com.blackbox.service.TaskPriorityNoticePolicy.*;
import static org.junit.jupiter.api.Assertions.*;

class TaskPriorityNoticePolicyTest {
    private static final UUID TASK = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Test void onlyPriorityKindsAreAppOnly() {
        for (Kind kind : Kind.values()) assertTrue(appOnly(kind.name()));
        for (String type : new String[]{null,"TASK_COMPLETION_REQUESTED","REVIEW_REQUESTED","TASK_DUE_TODAY","TASK_PRIORITY_UNKNOWN"})
            assertFalse(appOnly(type));
    }

    @ParameterizedTest @CsvSource({
            ",LOW,NONE", ",MEDIUM,NONE", ",HIGH,TASK_PRIORITY_HIGH", ",URGENT,TASK_PRIORITY_URGENT",
            "LOW,MEDIUM,NONE", "LOW,HIGH,TASK_PRIORITY_HIGH", "MEDIUM,HIGH,TASK_PRIORITY_HIGH",
            "LOW,URGENT,TASK_PRIORITY_URGENT", "MEDIUM,URGENT,TASK_PRIORITY_URGENT", "HIGH,URGENT,TASK_PRIORITY_URGENT",
            "HIGH,HIGH,NONE", "URGENT,URGENT,NONE", "URGENT,HIGH,NONE", "HIGH,MEDIUM,NONE", "MEDIUM,LOW,NONE"})
    void alertsOnlyForNewHighOrRaisedPriority(Priority before, Priority after, String expected) {
        assertEquals(expected, raised(before, after).map(Enum::name).orElse("NONE"));
    }

    @ParameterizedTest @CsvSource({"LOW,NONE", "MEDIUM,NONE", "HIGH,TASK_PRIORITY_HIGH", "URGENT,TASK_PRIORITY_URGENT"})
    void newAssigneeCanReceiveTheExistingHighPriority(Priority current, String expected) {
        assertEquals(expected, forNewAssignee(current).map(Enum::name).orElse("NONE"));
    }

    @Test void storedDatabaseTimeProducesStableAndDistinctKeys() {
        var t = OffsetDateTime.parse("2026-11-30T09:30:00.123456+09:00");
        String key = changeKey(Kind.TASK_PRIORITY_HIGH, TASK, t);
        assertEquals(key, changeKey(Kind.TASK_PRIORITY_HIGH, TASK, t.withOffsetSameInstant(java.time.ZoneOffset.UTC)));
        assertEquals(key, changeKey(Kind.TASK_PRIORITY_HIGH, TASK, t.plusNanos(999)));
        assertNotEquals(key, changeKey(Kind.TASK_PRIORITY_HIGH, TASK, t.plusNanos(1_000)));
        assertNotEquals(key, changeKey(Kind.TASK_PRIORITY_URGENT, TASK, t));
        assertNotEquals(key, changeKey(Kind.TASK_PRIORITY_HIGH, UUID.randomUUID(), t));
        assertNotEquals(key, assignmentKey(Kind.TASK_PRIORITY_HIGH, TASK, 1));
        assertEquals(assignmentKey(Kind.TASK_PRIORITY_HIGH, TASK, 1), assignmentKey(Kind.TASK_PRIORITY_HIGH, TASK, 1));
        assertNotEquals(assignmentKey(Kind.TASK_PRIORITY_HIGH, TASK, 1), assignmentKey(Kind.TASK_PRIORITY_HIGH, TASK, 2));
        assertTrue(key.length() <= 200);
    }

    @Test void missingPriorityIsNotSilentlyTreatedAsAnAssignment() {
        assertThrows(NullPointerException.class, () -> forNewAssignee(null));
        assertThrows(NullPointerException.class, () -> raised(Priority.LOW, null));
    }
}
