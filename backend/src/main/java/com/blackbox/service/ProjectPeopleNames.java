package com.blackbox.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 가명으로 바꿀 이름을 모은다(K-30 5장·7장). 도우미와 회의·일정 AI 호출이 함께 쓴다. 도구 결과에 이름이 나올 수 있는 사람이다.
 * 현재 멤버뿐 아니라 나간 뒤에도 업무 담당자·경보 대상·제출 담당자로 남아 있는 사용자를 함께 넣는다.
 */
@Component
public class ProjectPeopleNames {
    private static final String SQL = """
            SELECT name FROM users WHERE id IN (
                SELECT user_id FROM project_members WHERE project_id = ?
                UNION SELECT a.user_id FROM task_assignees a JOIN tasks t ON t.id = a.task_id WHERE t.project_id = ?
                UNION SELECT user_id FROM alerts WHERE project_id = ? AND user_id IS NOT NULL
                UNION SELECT owner_id FROM deliverables WHERE project_id = ? AND owner_id IS NOT NULL)""";

    private final JdbcTemplate jdbc;

    public ProjectPeopleNames(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Pseudonyms of(UUID projectId) {
        return Pseudonyms.of(jdbc.queryForList(SQL, String.class, projectId, projectId, projectId, projectId));
    }
}
