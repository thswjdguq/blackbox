package com.blackbox.service;

import com.blackbox.dto.ActionItemDto;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** K-30 7장. 회의·일정 AI 호출도 프로젝트 사람의 실명을 가명으로 보내고 답을 실명으로 되돌린다 */
class AiServicePseudonymTest {
    final UUID projectId = UUID.randomUUID();
    final List<String> sent = new ArrayList<>();
    final LlmClient client = new LlmClient() {
        @Override public boolean isConfigured() { return true; }
        @Override public String summarizeMeeting(String title, String purpose, String notes, String decisions) {
            sent.addAll(List.of(title, purpose, notes, decisions)); return "구성원1님이 구성원2님에게 맡겼습니다.";
        }
        @Override public List<ActionItemDto> extractStructuredActionItems(String notes, String decisions, OffsetDateTime meetingDate) {
            sent.addAll(List.of(notes, decisions)); return List.of(new ActionItemDto("구성원2 초안 검토", "구성원2", "2026-12-10", "HIGH"));
        }
        @Override public String rawCall(String userPrompt, int maxTokens) {
            sent.add(userPrompt); return "{\"evidence\":\"구성원1이 정리한다\"}";
        }
    };
    final ProjectPeopleNames people = mock(ProjectPeopleNames.class);
    final AiService ai = new AiService(List.of(client), people);

    { when(people.of(projectId)).thenReturn(Pseudonyms.of(List.of("김팀장", "이팀원"))); }

    @Test void meetingTextLeavesAsPseudonymsAndTheAnswerComesBackWithRealNames() {
        assertEquals("김팀장님이 이팀원님에게 맡겼습니다.", ai.summarizeMeeting(projectId, "김팀장 회의", "목적", "이팀원이 발표", "김팀장이 정리"));
        assertEquals(List.of("구성원1 회의", "목적", "구성원2이 발표", "구성원1이 정리"), sent);
    }

    @Test void actionItemsComeBackWithRealNamesInTitleAndAssignee() {
        List<ActionItemDto> items = ai.extractStructuredActionItems(projectId, "이팀원이 초안을 검토한다", "", null);
        assertEquals(List.of("구성원2이 초안을 검토한다", ""), sent);
        assertEquals(new ActionItemDto("이팀원 초안 검토", "이팀원", "2026-12-10", "HIGH"), items.get(0));
    }

    @Test void aRawCallAnswerStaysValidJsonForANameWithAQuote() {
        // 결정사항 추출과 일정 추천은 rawCall 응답을 JSON으로 읽는다. 따옴표가 든 이름을 되돌려도 JSON이 깨지지 않아야 한다
        when(people.of(projectId)).thenReturn(Pseudonyms.of(List.of("김\"민지")));
        String answer = ai.rawCall(projectId, "회의록: 김\"민지이 정리한다", 3500);
        assertEquals(List.of("회의록: 구성원1이 정리한다"), sent);
        assertEquals("{\"evidence\":\"김\\\"민지이 정리한다\"}", answer);
    }

    @Test void aRawCallLikeOutcomeExtractionKeepsEvidenceMatchingTheOriginalNotes() {
        // 결정·할 일 추출은 근거가 회의록 원문에 그대로 있어야 받는다. 되돌린 근거가 원문과 같아야 한다
        String answer = ai.rawCall(projectId, "회의록: 김팀장이 정리한다", 3500);
        assertEquals(List.of("회의록: 구성원1이 정리한다"), sent);
        assertTrue("회의록: 김팀장이 정리한다".contains(answer.replaceAll(".*\"evidence\":\"([^\"]+)\".*", "$1")), answer);
    }
}
