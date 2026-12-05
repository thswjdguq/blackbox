package com.blackbox.agent.model;

import com.blackbox.agent.tool.AgentTool;
import com.blackbox.service.Pseudonyms;

import java.util.List;

/**
 * 모델 경계를 감싸 구성원 실명이 모델로 나가지 않게 한다(K-30 5장).
 * 지시문·자료·도구 결과를 가명으로 바꿔 보낸다. 지시문은 서버가 쓴 글이라 가명 형식의 예시를 원문 표기로 보호하지 않는다. 도구의 인자는 id뿐이라 그대로 넘긴다.
 * 응답은 가명인 채로 돌려준다. 응답이 화면의 글인지 JSON인지는 호출한 쪽만 알므로, 되돌리기는 호출한 쪽이
 * {@link Pseudonyms#unmask}나 {@link Pseudonyms#unmaskJson}으로 한다. 다시 보낼 글은 실명으로 되돌린 뒤 넘겨야 한다.
 */
public record PseudonymousModel(AgentModel delegate, Pseudonyms names) implements AgentModel {
    @Override public boolean available() { return delegate.available(); }

    @Override public String generate(String instructions, String input, List<AgentTool> tools) {
        List<AgentTool> masked = tools.stream().map(this::masked).toList();
        return delegate.generate(names.maskInstructions(instructions), names.mask(input), masked);
    }

    private AgentTool masked(AgentTool tool) {
        return new AgentTool() {
            @Override public String name() { return tool.name(); }
            @Override public String description() { return tool.description(); }
            @Override public String inputSchema() { return tool.inputSchema(); }
            @Override public String call(String argumentsJson) { return names.mask(tool.call(argumentsJson)); }
        };
    }
}
