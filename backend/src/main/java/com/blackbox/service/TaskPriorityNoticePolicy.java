package com.blackbox.service;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** K-42의 우선순위 상향/새 배정 사건. 호출자가 현재 담당자·권한·행위자 본인 제외를 확인한다. */
public final class TaskPriorityNoticePolicy {
    private TaskPriorityNoticePolicy() {}

    public enum Priority { LOW, MEDIUM, HIGH, URGENT }
    public enum Kind { TASK_PRIORITY_HIGH, TASK_PRIORITY_URGENT }

    /** 우선순위 종류는 앱 전용이다. 메일 제외 판단도 이 목록을 사용한다. */
    public static boolean appOnly(String type) {
        for (Kind kind : Kind.values()) if (kind.name().equals(type)) return true;
        return false;
    }

    /** before=null은 신규 업무다. 같은 값·하향·낮은 우선순위는 사건을 만들지 않는다. */
    public static Optional<Kind> raised(Priority before, Priority after) {
        Objects.requireNonNull(after);
        return before != null && after.ordinal() <= before.ordinal() ? Optional.empty() : forNewAssignee(after);
    }

    /** 새 담당자에게 알릴 현재의 높은 우선순위. 기존 담당자는 호출 대상에 포함하지 않는다. */
    public static Optional<Kind> forNewAssignee(Priority priority) {
        return switch (Objects.requireNonNull(priority)) {
            case HIGH -> Optional.of(Kind.TASK_PRIORITY_HIGH);
            case URGENT -> Optional.of(Kind.TASK_PRIORITY_URGENT);
            default -> Optional.empty();
        };
    }

    /** flush 뒤 DB에서 읽은 변경 시각을 사용한다. 시각의 zone 표기나 나노초 차이로 중복 사건을 만들지 않는다. */
    public static String changeKey(Kind kind, UUID taskId, OffsetDateTime updatedAt) {
        var instant = Objects.requireNonNull(updatedAt).toInstant();
        long micros = Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1_000);
        return key(kind, "CHANGE", taskId, micros);
    }

    public static String assignmentKey(Kind kind, UUID taskId, long assignedAtEpochMicros) {
        return key(kind, "ASSIGN", taskId, assignedAtEpochMicros);
    }

    private static String key(Kind kind, String source, UUID taskId, long micros) {
        return Objects.requireNonNull(kind).name() + ":" + source + ":" + Objects.requireNonNull(taskId) + ":" + micros;
    }
}
