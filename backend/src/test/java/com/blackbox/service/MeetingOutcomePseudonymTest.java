package com.blackbox.service;

import com.blackbox.dto.ActionItemDto;
import com.blackbox.dto.MeetingResponse;
import com.blackbox.entity.Project;
import com.blackbox.entity.ProjectMember;
import com.blackbox.entity.User;
import com.blackbox.repository.ProjectMemberRepository;
import com.blackbox.repository.ProjectRepository;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 결정사항·할 일 추출은 모델이 인용한 근거가 회의록 원문에 그대로 있어야 받는다(#273 B 리뷰).
 * 실제 AiService와 MeetingOutcomeService 사이에서, 가명으로 보낸 회의록을 그대로 인용한 근거가 되돌린 뒤 원문과 같은지 본다
 */
class MeetingOutcomePseudonymTest {
    final List<String> prompts = new ArrayList<>();
    /** 받은 회의록에서 문장 두 개를 그대로 인용한다. 실제 모델처럼 가명이 든 글을 그대로 옮긴다 */
    final LlmClient quoting = new LlmClient() {
        @Override public boolean isConfigured() { return true; }
        @Override public String summarizeMeeting(String title, String purpose, String notes, String decisions) { throw new UnsupportedOperationException(); }
        @Override public List<ActionItemDto> extractStructuredActionItems(String notes, String decisions, OffsetDateTime meetingDate) { throw new UnsupportedOperationException(); }
        @Override public String rawCall(String userPrompt, int maxTokens) {
            prompts.add(userPrompt);
            String notes = userPrompt.substring(userPrompt.indexOf("--- 회의록 시작 ---\n") + "--- 회의록 시작 ---\n".length(), userPrompt.indexOf("\n--- 회의록 끝 ---"));
            String[] sentences = notes.split("(?<=\\.) ");
            return "{\"decisions\":[{\"text\":\"발표 담당\",\"evidence\":\"" + sentences[0] + "\"}],"
                    + "\"actions\":[{\"text\":\"설문 작성\",\"evidence\":\"" + sentences[1] + "\"}]}";
        }
    };
    final ProjectPeopleNames people = mock(ProjectPeopleNames.class);
    final MeetingService meetings = mock(MeetingService.class);
    final ProjectRepository projects = mock(ProjectRepository.class);
    final ProjectMemberRepository members = mock(ProjectMemberRepository.class);
    final MeetingOutcomeService service = new MeetingOutcomeService(meetings, new ProjectAccessChecker(projects, members),
            new AiService(List.of(quoting), people), new ObjectMapper());

    @Test void quotedEvidenceMatchesTheOriginalNotesEvenWithAnAliasLikeWord() {
        Project project = new Project(); project.setId(UUID.randomUUID());
        User user = new User(); user.setId(UUID.randomUUID());
        UUID meetingId = UUID.randomUUID();
        ProjectMember member = new ProjectMember(); member.setRole("MEMBER");
        when(projects.findById(project.getId())).thenReturn(Optional.of(project));
        when(members.findByProjectAndUser(project, user)).thenReturn(Optional.of(member));
        when(people.of(project.getId())).thenReturn(Pseudonyms.of(List.of("김민지")));
        String notes = "김민지가 월요일에 발표한다. 구성원1이 설문을 맡는다.";
        when(meetings.getMeeting(project.getId(), meetingId, user)).thenReturn(new MeetingResponse(
                meetingId, project.getId(), "회의", null, null, notes, null, null, null, null, null, user.getId(), null));

        var outcomes = service.extract(project.getId(), meetingId, user);

        assertFalse(prompts.get(0).contains("김민지"), prompts.get(0));
        assertTrue(prompts.get(0).contains("구성원1가 월요일에 발표한다. 구성원#1이 설문을 맡는다."), prompts.get(0));
        assertEquals("김민지가 월요일에 발표한다.", outcomes.decisions().get(0).evidence());
        assertEquals("구성원1이 설문을 맡는다.", outcomes.actions().get(0).evidence(), "원문의 구성원1은 원문 그대로 돌아와 근거 검사를 통과한다");
    }
}
