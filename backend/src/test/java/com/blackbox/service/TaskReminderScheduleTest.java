package com.blackbox.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.*;
import java.util.UUID;

import static com.blackbox.service.TaskReminderSchedule.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class TaskReminderScheduleTest {
    private static final UUID TASK = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final LocalDate DUE = LocalDate.of(2026, 12, 2);

    private TaskReminderSchedule at(String kst) {
        return new TaskReminderSchedule(Clock.fixed(OffsetDateTime.parse(kst).toInstant(), ZoneOffset.UTC));
    }

    @Test void beginsAtNineInKoreaRatherThanTheClockZone() {
        assertTrue(at("2026-12-01T08:59:59.999999+09:00").current(TASK, DUE).isEmpty());
        var instant = Instant.parse("2026-12-01T00:00:00Z");
        for (ZoneId clockZone : new ZoneId[]{ZoneOffset.UTC, ZoneId.of("America/New_York"), ZoneId.of("Asia/Tokyo")}) {
            var schedule = new TaskReminderSchedule(Clock.fixed(instant, clockZone));
            assertEquals(TASK_DUE_TOMORROW, schedule.current(TASK, DUE).orElseThrow().kind());
        }
    }

    @ParameterizedTest @CsvSource({
            "2026-12-01,2026-12-02,TASK_DUE_TOMORROW", "2026-12-02,2026-12-02,TASK_DUE_TODAY",
            "2026-12-03,2026-12-02,TASK_OVERDUE", "2026-12-31,2027-01-01,TASK_DUE_TOMORROW",
            "2027-01-01,2026-12-31,TASK_OVERDUE", "2028-02-28,2028-02-29,TASK_DUE_TOMORROW",
            "2028-02-29,2028-02-29,TASK_DUE_TODAY", "2028-03-01,2028-02-29,TASK_OVERDUE",
            "2026-02-28,2026-03-01,TASK_DUE_TOMORROW", "2026-04-01,2026-03-31,TASK_OVERDUE"})
    void calendarBoundaries(String today, String due, TaskReminderSchedule.Kind expected) {
        assertEquals(expected, at(today + "T09:00:00+09:00").current(TASK, LocalDate.parse(due)).orElseThrow().kind());
    }

    @Test void skipsMissingDistantAndLongOverdueDates() {
        var schedule = at("2026-12-01T12:00:00+09:00");
        assertTrue(schedule.current(TASK, null).isEmpty());
        assertTrue(schedule.current(TASK, LocalDate.of(2026, 12, 3)).isEmpty());
        assertTrue(schedule.current(TASK, LocalDate.of(2026, 11, 29)).isEmpty());
    }

    @Test void midnightDoesNotReplayYesterdaysPhase() {
        var today = at("2026-12-02T09:00:00+09:00").current(TASK, DUE).orElseThrow();
        assertFalse(at("2026-12-03T00:00:00+09:00").isCurrent(today, TASK, DUE));
        assertFalse(at("2026-12-03T09:00:00+09:00").isCurrent(today, TASK, DUE));
        assertEquals(TASK_OVERDUE, at("2026-12-03T09:00:00+09:00").current(TASK, DUE).orElseThrow().kind());
    }

    @Test void repeatedScanAndReturningToTheSameDeadlineUseTheSameKey() {
        var first = at("2026-12-01T09:00:00+09:00").current(TASK, DUE).orElseThrow();
        var later = at("2026-12-01T23:59:59+09:00").current(TASK, DUE).orElseThrow();
        assertEquals(first.key(), later.key());
        assertEquals(first, TaskReminderSchedule.Event.parse(first.key()));
        assertTrue(at("2026-12-01T12:00:00+09:00").isCurrent(first, TASK, DUE));
        assertFalse(at("2026-12-01T12:00:00+09:00").isCurrent(first, UUID.randomUUID(), DUE));
        assertFalse(at("2026-12-01T12:00:00+09:00").isCurrent(first, TASK, DUE.plusDays(1)));
        assertFalse(at("2026-12-01T12:00:00+09:00").isCurrent(first, TASK, null));
        assertEquals(first.key(), at("2026-12-01T18:00:00+09:00").current(TASK, DUE).orElseThrow().key());
    }

    @Test void taskDateAndStageRemainDistinct() {
        var before = at("2026-12-01T10:00:00+09:00").current(TASK, DUE).orElseThrow();
        var today = at("2026-12-02T10:00:00+09:00").current(TASK, DUE).orElseThrow();
        var otherTask = at("2026-12-01T10:00:00+09:00").current(UUID.randomUUID(), DUE).orElseThrow();
        assertNotEquals(before.key(), today.key());
        assertNotEquals(before.key(), otherTask.key());
        assertTrue(before.key().length() <= 200);
    }

    @ParameterizedTest @NullAndEmptySource @ValueSource(strings={
            "TASK_DUE_TOMORROW", "TASK_DUE_TOMORROW:1-1-1-1-1:2026-12-02",
            "TASK_DUE_TOMORROW:11111111-1111-4111-8111-111111111111:2026-02-30",
            "TASK_DUE_TOMORROW:11111111-1111-4111-8111-111111111111:2026-12-02:extra",
            "TASK_PRIORITY_HIGH:11111111-1111-4111-8111-111111111111:2026-12-02",
            "TASK_DUE_TODAY:11111111-1111-4111-8111-111111111111: 2026-12-02"})
    void rejectsMalformedOrForeignEventKeys(String key) {
        assertThrows(IllegalArgumentException.class, () -> TaskReminderSchedule.Event.parse(key));
    }
}
