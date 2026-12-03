package com.blackbox.repository;

import com.blackbox.entity.Project;
import com.blackbox.entity.Task;
import com.blackbox.entity.Deliverable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TaskRepository extends JpaRepository<Task, UUID> {
    interface ReminderCandidate { UUID getId(); UUID getProjectId(); }

    @Query(value = """
            SELECT t.id AS id, t.project_id AS "projectId" FROM tasks t
            JOIN projects p ON p.id=t.project_id
            WHERE t.status<>'DONE' AND p.archived_at IS NULL AND t.due_date BETWEEN :start AND :end
              AND (CAST(:after AS uuid) IS NULL OR t.id>CAST(:after AS uuid))
            ORDER BY t.id LIMIT :size
            """, nativeQuery = true)
    List<ReminderCandidate> reminderCandidates(@Param("start") LocalDate start, @Param("end") LocalDate end,
            @Param("after") UUID after, @Param("size") int size);
    boolean existsByDeliverable(com.blackbox.entity.Deliverable deliverable);
    boolean existsByRequirement(com.blackbox.entity.DeliverableRequirement requirement);
    // 목록 응답에 쓰는 단일 연관을 함께 읽어 업무 수만큼 지연 조회가 늘지 않게 한다.
    @EntityGraph(attributePaths = {"deliverable", "requirement", "createdBy", "predecessor", "completionRequestedBy", "completionApprovedBy"})
    List<Task> findByProjectOrderByCreatedAtDesc(Project project);
    @EntityGraph(attributePaths = {"deliverable", "requirement", "createdBy", "predecessor", "completionRequestedBy", "completionApprovedBy"})
    List<Task> findByProjectAndStatusOrderByCreatedAtDesc(Project project, String status);
    Optional<Task> findByIdAndProject(UUID id, Project project);
    boolean existsByPredecessor(Task task);
    boolean existsByPredecessorAndStatusNot(Task task, String status);
    long countByProjectAndDeliverable(Project project, Deliverable deliverable);
    long countByProjectAndDeliverableAndStatus(Project project, Deliverable deliverable, String status);
}
