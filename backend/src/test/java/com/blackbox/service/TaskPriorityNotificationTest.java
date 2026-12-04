package com.blackbox.service;

import com.blackbox.entity.*;
import com.blackbox.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TaskPriorityNotificationTest {
    final UserNotificationRepository rows = mock(UserNotificationRepository.class);
    final ProjectMemberRepository members = mock(ProjectMemberRepository.class);
    final EmailOutboxQueue queue = mock(EmailOutboxQueue.class);
    final ProjectAccessChecker access = mock(ProjectAccessChecker.class);
    final NotificationService service = new NotificationService(rows, members, access, queue, true);
    final Project project = new Project();
    final Task task = new Task();
    final User actor = user(), peer = user(), observer = user(), outsider = user();

    @BeforeEach void setup() {
        project.setId(UUID.randomUUID()); task.setId(UUID.randomUUID()); task.setProject(project);
        task.setTitle("합성 조사 정리"); task.setStatus("IN_PROGRESS"); task.setPriority("HIGH");
        task.setUpdatedAt(OffsetDateTime.parse("2026-12-03T10:00:00.123456+09:00"));
        when(members.findByProject(project)).thenReturn(List.of(member(actor,"LEADER"), member(peer,"MEMBER"), member(observer,"OBSERVER")));
        when(rows.insertIgnoringDuplicate(any(),any(),any(),any(),any(),any(),any(),any(),any(),any(),any(),any(),any())).thenReturn(1);
    }

    @Test void raiseUsesDatabaseMicrosAndOnlyCurrentAssigneesExceptActor() {
        service.priorityRaised(task, "MEDIUM", actor, List.of(actor,peer,peer,observer,outsider));
        verify(rows).insertIgnoringDuplicate(eq(project.getId()),eq(peer.getId()),eq(actor.getId()),eq(actor.getName()),
                eq("TASK_PRIORITY_HIGH"),eq(TaskPriorityNoticePolicy.changeKey(TaskPriorityNoticePolicy.Kind.TASK_PRIORITY_HIGH, task.getId(),task.getUpdatedAt())),
                eq(task.getId()),eq(task.getTitle()),isNull(),isNull(),isNull(),isNull(),any());
        verifyNoInteractions(queue);
    }

    @Test void repeatedSameLowerAndDescriptionOnlyChangesAreSilent() {
        for (String before : List.of("HIGH","URGENT")) service.priorityRaised(task,before,actor,List.of(peer));
        task.setPriority("MEDIUM"); service.priorityRaised(task,"LOW",actor,List.of(peer));
        verifyNoInteractions(rows,queue);
    }

    @Test void unknownOrNullPriorityDoesNotThrowOrPublish() {
        for (String before : Arrays.asList(null,"OLD_VALUE","high"))
            assertDoesNotThrow(() -> service.priorityRaised(task,before,actor,List.of(peer)));
        for (String after : Arrays.asList(null,"OLD_VALUE","high")) {
            task.setPriority(after);
            assertDoesNotThrow(() -> service.priorityRaised(task,"MEDIUM",actor,List.of(peer)));
        }
        verifyNoInteractions(rows,queue);
    }

    @Test void urgentRaiseAndNewAssignmentHaveDifferentStableKeysAndNoPriorityMail() {
        task.setPriority("URGENT");
        when(rows.assignedAtMicros(task.getId(),peer.getId())).thenReturn(Optional.of(123456L));
        service.priorityRaised(task,"HIGH",actor,List.of(peer));
        service.assigned(task,List.of(peer),actor);
        verify(rows).insertIgnoringDuplicate(any(),eq(peer.getId()),any(),any(),eq("TASK_PRIORITY_URGENT"),
                eq("TASK_PRIORITY_URGENT:ASSIGN:"+task.getId()+":123456"),any(),any(),any(),any(),any(),any(),any());
        verify(queue).task(eq("TASK_ASSIGNED"),any(),same(task),same(actor),same(peer),any());
        verifyNoMoreInteractions(queue);
    }

    @Test void disabledFlagPreservesAssignmentButSuppressesPriority() {
        var disabled = new NotificationService(rows,members,access,queue);
        when(rows.assignedAtMicros(task.getId(),peer.getId())).thenReturn(Optional.of(123456L));
        disabled.priorityRaised(task,"MEDIUM",actor,List.of(peer));
        disabled.assigned(task,List.of(peer),actor);
        verify(rows).insertIgnoringDuplicate(any(),any(),any(),any(),eq("TASK_ASSIGNED"),any(),any(),any(),any(),any(),any(),any(),any());
        verify(rows,never()).insertIgnoringDuplicate(any(),any(),any(),any(),startsWith("TASK_PRIORITY_"),any(),any(),any(),any(),any(),any(),any(),any());
    }

    @Test void doneArchivedAndUnassignedTasksCreateNoPriorityNotice() {
        task.setStatus("DONE"); service.priorityRaised(task,"MEDIUM",actor,List.of(peer));
        task.setStatus("TODO"); project.setArchivedAt(OffsetDateTime.now()); service.priorityRaised(task,"MEDIUM",actor,List.of(peer));
        project.setArchivedAt(null); service.priorityRaised(task,"MEDIUM",actor,List.of());
        verifyNoInteractions(rows,queue);
    }

    static User user() { var u=new User(); u.setId(UUID.randomUUID()); u.setName("합성 팀원"); return u; }
    ProjectMember member(User user,String role) { var m=new ProjectMember(); m.setProject(project); m.setUser(user); m.setRole(role); return m; }
}
