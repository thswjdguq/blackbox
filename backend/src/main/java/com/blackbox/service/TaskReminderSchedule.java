package com.blackbox.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** K-42 스캔과 발송 재확인이 공유하는 날짜·09시 판정. DB/SMTP를 호출하지 않는다. */
public final class TaskReminderSchedule {
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final LocalTime START = LocalTime.of(9, 0);
    private final Clock clock;

    public TaskReminderSchedule(Clock clock) { this.clock = Objects.requireNonNull(clock); }

    public enum Kind { TASK_DUE_TOMORROW, TASK_DUE_TODAY, TASK_OVERDUE }

    public static boolean supports(String type) {
        for (Kind kind : Kind.values()) if (kind.name().equals(type)) return true;
        return false;
    }

    /** taskId·기한·단계만으로 같은 사건을 표현한다. 수신자는 기존 DB의 고유 키 두 번째 칸이다. */
    public record Event(Kind kind, UUID taskId, LocalDate dueDate) {
        public Event {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(taskId);
            Objects.requireNonNull(dueDate);
        }

        public String key() { return kind.name() + ":" + taskId + ":" + dueDate; }

        /** 내부 저장 키만 받는다. 다른 알림 종류·비표준 id/날짜·남는 칸을 마감 사건으로 해석하지 않는다. */
        public static Event parse(String key) {
            if (key == null) throw invalidKey();
            String[] parts = key.split(":", -1);
            if (parts.length != 3) throw invalidKey();
            try {
                Event value = new Event(Kind.valueOf(parts[0]), UUID.fromString(parts[1]), LocalDate.parse(parts[2]));
                if (!value.key().equals(key)) throw invalidKey();
                return value;
            } catch (IllegalArgumentException | java.time.DateTimeException error) {
                throw invalidKey();
            }
        }

        private static IllegalArgumentException invalidKey() {
            return new IllegalArgumentException("업무 마감 알림 키 형식이 올바르지 않습니다.");
        }
    }

    /** 현재 날짜의 단계만 반환한다. 업무/프로젝트/담당자 권한 검사는 호출자가 현재 자료로 별도 수행해야 한다. */
    public Optional<Event> current(UUID taskId, LocalDate dueDate) {
        Objects.requireNonNull(taskId);
        if (dueDate == null) return Optional.empty();
        var now = clock.instant().atZone(ZONE);
        if (now.toLocalTime().isBefore(START)) return Optional.empty();
        long days = ChronoUnit.DAYS.between(now.toLocalDate(), dueDate);
        Kind kind = days == 1 ? Kind.TASK_DUE_TOMORROW
                : days == 0 ? Kind.TASK_DUE_TODAY
                : days == -1 ? Kind.TASK_OVERDUE : null;
        return kind == null ? Optional.empty() : Optional.of(new Event(kind, taskId, dueDate));
    }

    /** 재시도 시 날짜·기한·대상이 달라졌으면 과거 사건을 발송 대상으로 되살리지 않는다. */
    public boolean isCurrent(Event stored, UUID currentTaskId, LocalDate currentDueDate) {
        Objects.requireNonNull(stored);
        return stored.taskId().equals(currentTaskId) && stored.dueDate().equals(currentDueDate)
                && current(stored.taskId(), currentDueDate).filter(stored::equals).isPresent();
    }
}
