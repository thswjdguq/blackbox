package com.blackbox.service;

import com.blackbox.dto.ActionItemDto;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Claude → OpenAI 폴백 오케스트레이터.
 * Task 27 — AiService 폴백 중앙화.
 *
 * Spring이 @Order 순서대로 List<LlmClient>를 주입하므로
 * ClaudeService(@Order(1)) → OpenAiService(@Order(2)) 우선순위가 자동으로 보장된다.
 */
@Service
public class AiService {

    private final List<LlmClient> clients;
    private final ProjectPeopleNames people;

    public AiService(List<LlmClient> clients, ProjectPeopleNames people) {
        this.clients = clients;
        this.people = people;
    }

    /** 설정된 첫 번째 LlmClient를 반환. 하나도 없으면 IllegalStateException. */
    private LlmClient active() {
        return clients.stream()
                .filter(LlmClient::isConfigured)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "AI API 키가 설정되지 않았습니다 (CLAUDE_API_KEY 또는 OPENAI_API_KEY 필요)"));
    }

    // 운영의 모델 호출은 요청 내용이 호출 로그에 남고 개인정보를 넣지 않는 것이 사용 조건이다(K-30 7장).
    // 그래서 모든 호출이 프로젝트를 받아 그 사람들의 이름을 가명으로 바꿔 보내고, 답은 실명으로 되돌린다

    public String summarizeMeeting(UUID projectId, String title, String purpose, String notes, String decisions) {
        Pseudonyms names = people.of(projectId);
        return names.unmask(active().summarizeMeeting(names.mask(title), names.mask(purpose), names.mask(notes), names.mask(decisions)));
    }

    public List<ActionItemDto> extractStructuredActionItems(UUID projectId, String notes, String decisions, OffsetDateTime meetingDate) {
        Pseudonyms names = people.of(projectId);
        return active().extractStructuredActionItems(names.mask(notes), names.mask(decisions), meetingDate).stream()
                .map(i -> new ActionItemDto(names.unmask(i.title()), names.unmask(i.assignee()), i.dueDate(), i.priority()))
                .toList();
    }

    /** 호출하는 쪽(결정사항 추출, 일정 추천)은 응답을 JSON으로 읽는다. 그래서 실명을 JSON 문자열 안의 모양으로 되돌린다 */
    public String rawCall(UUID projectId, String userPrompt, int maxTokens) {
        Pseudonyms names = people.of(projectId);
        return names.unmaskJson(active().rawCall(names.mask(userPrompt), maxTokens));
    }
}
