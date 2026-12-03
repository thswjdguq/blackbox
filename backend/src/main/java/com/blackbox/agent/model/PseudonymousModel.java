package com.blackbox.agent.model;

import com.blackbox.agent.tool.AgentTool;
import com.blackbox.service.Pseudonyms;

import java.util.List;

/**
 * 모델 경계를 감싸 구성원 실명이 모델로 나가지 않게 한다(K-30 5장).
 * 지시문·자료·도구 결과는 가명으로 바꿔 보내고, 답은 실명으로 되돌려 돌려준다. 도구의 인자는 id뿐이라 그대로 넘긴다.
 * 형식을 다시 요청하는 호출도 이 경계를 지나므로, 실명으로 되돌린 앞의 답이 다시 나갈 때도 가명이 된다.
 */
public record PseudonymousModel(AgentModel delegate, Pseudonyms names) implements AgentModel {
    @Override public boolean available() { return delegate.available(); }

    @Override public String generate(String instructions, String input, List<AgentTool> tools) {
        List<AgentTool> masked = tools.stream().map(this::masked).toList();
        return names.unmask(delegate.generate(names.mask(instructions), names.mask(input), masked));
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
