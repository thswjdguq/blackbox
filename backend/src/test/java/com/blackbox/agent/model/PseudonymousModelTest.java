package com.blackbox.agent.model;

import com.blackbox.agent.tool.AgentTool;
import com.blackbox.service.Pseudonyms;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** K-30 5장의 가명 처리. 모델로 나가는 글에는 실명이 없고, 응답의 가명은 쓰는 곳에 맞는 모양의 실명으로 돌아온다 */
class PseudonymousModelTest {
    final Pseudonyms names = Pseudonyms.of(Arrays.asList("이팀원", " 김팀장 ", "김팀", "김팀장", "한", null));

    @Test void numbersFollowNameOrderAndLongerNamesWin() {
        // 김팀 < 김팀장 < 이팀원 순서. "김팀장"이 "김팀"보다 먼저 맞는다. 한 글자 이름과 null은 뺀다
        assertEquals("구성원2·구성원1·구성원3, 한 사람", names.mask("김팀장·김팀·이팀원, 한 사람"));
        assertEquals("김팀장·김팀·이팀원", names.unmask("구성원2·구성원1·구성원3"));
    }

    @Test void onlyAliasesThatPointToSomeoneComeBack() {
        // 띄어 쓴 수량, 없는 번호, 아주 긴 번호는 그대로 둔다
        assertEquals("구성원 2명, 구성원9, 구성원99999999999999 / 김팀장님", names.unmask("구성원 2명, 구성원9, 구성원99999999999999 / 구성원2님"));
        assertNull(names.mask(null));
        assertEquals("김팀장", Pseudonyms.of(List.of()).unmask("김팀장"));
        assertEquals("구성원1", Pseudonyms.of(List.of()).unmask("구성원1"));
    }

    @Test void namesInsideJsonAreFoundEscapedAndRestoredWithoutBreakingJson() {
        // 따옴표·역슬래시가 든 이름은 JSON 안에서 이스케이프된 모양으로 나온다(#273 B 리뷰 P1)
        Pseudonyms odd = Pseudonyms.of(List.of("김\"민지", "박\\영"));
        assertEquals("{\"name\":\"구성원1\",\"memo\":\"구성원2 확인\"} / 구성원1", odd.mask("{\"name\":\"김\\\"민지\",\"memo\":\"박\\\\영 확인\"} / 김\"민지"));
        assertEquals("{\"text\":\"김\\\"민지이 검토\"}", odd.unmaskJson("{\"text\":\"구성원1이 검토\"}"));
        assertEquals("김\"민지이 검토", odd.unmask("구성원1이 검토"));
    }

    @Test void aliasLikeTextAlreadyInTheSourceNeverTurnsIntoSomeone() {
        // 원문의 "구성원1"은 #을 붙여 보내고 되돌릴 때 원문 그대로 돌린다. 실제 사람의 이름으로 바뀌지 않는다(#273 B 리뷰 P2)
        Pseudonyms one = Pseudonyms.of(List.of("김민지"));
        String source = "자료: 구성원1의 설문 응답, 구성원#2와 구성원 3명, 김민지의 의견";
        String sent = one.mask(source);
        assertEquals("자료: 구성원#1의 설문 응답, 구성원##2와 구성원 3명, 구성원1의 의견", sent);
        assertEquals(source, one.unmask(sent), "보냈다 되돌리면 원문과 글자까지 같다");
        assertEquals(source, one.unmaskJson(sent));
    }

    @Test void instructionsKeepTheAliasExampleAndOnlyNamesChange() {
        // 지시문은 서버가 쓴 글이다. 가명 형식의 예시를 원문 표기로 보호하지 않고, 이름만 바꾼다
        assertEquals("가명은 \"구성원1\"처럼 쓴다. 구성원2를 언급하지 마라", names.maskInstructions("가명은 \"구성원1\"처럼 쓴다. 김팀장를 언급하지 마라"));
    }

    @Test void theModelSeesOnlyPseudonymsAndTheCallerRestoresTheAnswer() {
        List<String> sent = new ArrayList<>();
        AgentModel fake = new AgentModel() {
            @Override public boolean available() { return true; }
            @Override public String generate(String instructions, String input, List<AgentTool> tools) {
                sent.add(instructions); sent.add(input); sent.add(tools.get(0).call("{\"deliverableId\":\"d1\"}"));
                return "구성원3님이 마감을 넘겼습니다.";
            }
        };
        List<String> toolArgs = new ArrayList<>();
        AgentTool tool = new AgentTool() {
            @Override public String name() { return "list_tasks"; }
            @Override public String description() { return "업무"; }
            @Override public String inputSchema() { return "{}"; }
            @Override public String call(String args) { toolArgs.add(args); return "[{\"assignees\":[\"이팀원\"],\"description\":\"김팀장이 검토\"}]"; }
        };

        String answer = new PseudonymousModel(fake, names).generate("김팀장을 부르지 마라", "이팀원은 바쁜가?", List.of(tool));

        assertEquals(List.of("구성원2을 부르지 마라", "구성원3은 바쁜가?", "[{\"assignees\":[\"구성원3\"],\"description\":\"구성원2이 검토\"}]"), sent);
        assertEquals(List.of("{\"deliverableId\":\"d1\"}"), toolArgs, "도구 인자는 그대로 넘긴다");
        assertEquals("구성원3님이 마감을 넘겼습니다.", answer, "응답은 가명인 채로 돌려주고 쓰는 곳이 되돌린다");
        assertEquals("이팀원님이 마감을 넘겼습니다.", names.unmask(answer));
    }
}
