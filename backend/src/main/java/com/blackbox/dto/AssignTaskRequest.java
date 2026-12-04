package com.blackbox.dto;

import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record AssignTaskRequest(
        @NotNull List<@NotNull(message = "담당자 ID는 비워 둘 수 없습니다") UUID> assigneeIds
) {}
