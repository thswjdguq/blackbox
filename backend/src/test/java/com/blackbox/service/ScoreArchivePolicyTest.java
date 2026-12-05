package com.blackbox.service;

import com.blackbox.entity.Project;
import com.blackbox.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.transaction.PlatformTransactionManager;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScoreArchivePolicyTest {
    final ProjectRepository projects = mock(ProjectRepository.class);
    final ProjectMemberRepository members = mock(ProjectMemberRepository.class);
    final ContributionScoreRepository scores = mock(ContributionScoreRepository.class);
    final MeetingRepository meetings = mock(MeetingRepository.class);
    final MeetingAttendeeRepository attendance = mock(MeetingAttendeeRepository.class);
    final TaskAssigneeRepository tasks = mock(TaskAssigneeRepository.class);
    final ScoreSnapshotService snapshots = mock(ScoreSnapshotService.class);
    final AlertService alerts = mock(AlertService.class);
    final EntityManager em = mock(EntityManager.class);
    final ScoreService service = new ScoreService(projects, members, scores, meetings, attendance, tasks, snapshots, alerts,
            new ProjectAccessChecker(projects, members), em, mock(PlatformTransactionManager.class));

    @Test void archivedProjectDoesNotReadInputsOrWriteScoresAndAlerts() {
        assertTrue(service.recalculate(project(true)).isEmpty());
        verifyNoInteractions(members, scores, meetings, attendance, tasks, snapshots, alerts);
    }

    @Test void scheduledBatchContinuesWithActiveProjectsOnly() {
        Project archived = project(true), active = project(false);
        when(projects.findAll()).thenReturn(List.of(archived, active));
        service.recalculateAll();
        verify(members).findByProject(active);
        verify(members, never()).findByProject(archived);
    }

    @Test void postCommitAsyncEntryChecksTheFreshProject() {
        Project archived = project(true);
        when(projects.findById(archived.getId())).thenReturn(Optional.of(archived));
        service.recalculateAsync(archived.getId());
        verify(projects).findById(archived.getId());
        verifyNoInteractions(members, scores, meetings, attendance, tasks, snapshots, alerts);
    }

    @Test void unarchivingAllowsTheNextCalculationWithoutDeletingHistory() {
        Project archived = project(true);
        service.recalculate(archived);
        archived.setArchivedAt(null);
        service.recalculate(archived);
        verify(members, times(1)).findByProject(archived);
        verifyNoInteractions(scores, alerts);
    }

    private Project project(boolean archived) {
        Project p = new Project(); p.setId(UUID.randomUUID());
        when(projects.findById(p.getId())).thenReturn(Optional.of(p));
        when(em.find(Project.class, p.getId(), LockModeType.PESSIMISTIC_WRITE)).thenReturn(p);
        if (archived) p.setArchivedAt(OffsetDateTime.now());
        return p;
    }
}
