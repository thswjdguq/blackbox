package com.blackbox.agent.run;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 모델의 답에서 JSON 객체 하나를 읽는다. 첫 "{"부터 따옴표 안을 건너뛰며 괄호 깊이를 세어, 루트 객체가 닫히면 그 뒤의 말과
 * 코드 블록 표시는 버린다. 루트가 닫히지 않았으면 남은 글을 모두 남긴다. 마지막 "}"에서 먼저 자르면 끝에서 괄호가 빠진 답의
 * 뒤쪽 카드를 잃기 때문이다(#243 손정협님 리뷰).
 * 그대로 읽히지 않으면 괄호의 짝만 맞춰 한 번 더 읽는다. Gemini가 카드 객체를 닫는 "}"를 빼고 목록의 "]"를 먼저 쓴 일이 있었다(A-83).
 * 따옴표 안의 글은 건드리지 않는다. 짝을 맞춘 결과도 카드 종류의 검증을 그대로 지나므로, 모양이 틀린 내용이 저장되지는 않는다
 */
final class ModelJson {
    private static final Logger log = LoggerFactory.getLogger(ModelJson.class);

    private ModelJson() {}

    /** 읽을 수 없으면 JacksonException을, "{"가 없으면 IllegalArgumentException을 던진다 */
    static JsonNode read(ObjectMapper json, String answer) {
        int start = answer.indexOf('{');
        if (start < 0) throw new IllegalArgumentException("답에 JSON 객체가 없다");
        int end = rootEnd(answer, start);
        String body = end < 0 ? answer.substring(start) : answer.substring(start, end + 1);
        try {
            return json.readTree(body);
        } catch (JacksonException e) {
            JsonNode repaired = json.readTree(balance(body));
            // 실제 모델 검사에서 짝 맞춤이 쓰였는지 알 수 있게 남긴다. 답의 내용은 프로젝트 기록이라 남기지 않는다
            log.info("모델 응답의 괄호 짝을 맞춰 다시 읽음");
            return repaired;
        }
    }

    /** start의 "{"가 닫히는 자리. 따옴표 안의 괄호는 세지 않는다. 끝까지 닫히지 않으면 -1 */
    static int rootEnd(String s, int start) {
        int depth = 0;
        boolean inString = false, escaped = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
            } else if (c == '"') inString = true;
            else if (c == '{' || c == '[') depth++;
            else if ((c == '}' || c == ']') && --depth == 0) return i;
        }
        return -1;
    }

    /**
     * 괄호의 짝을 맞춘다. 닫는 괄호가 지금 열린 것과 다르면, 그 괄호가 닫을 곳까지 빠진 닫는 괄호를 앞에 넣는다.
     * 열린 적 없는 닫는 괄호는 뺀다. 끝까지 열려 있는 괄호는 순서대로 닫는다
     */
    static String balance(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        Deque<Character> open = new ArrayDeque<>();
        boolean inString = false, escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                out.append(c);
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            switch (c) {
                case '"' -> { inString = true; out.append(c); }
                case '{' -> { open.push('}'); out.append(c); }
                case '[' -> { open.push(']'); out.append(c); }
                case '}', ']' -> {
                    if (!open.contains(c)) continue;               // 열린 적 없는 닫는 괄호
                    while (open.peek() != c) out.append(open.pop());  // 빠진 닫는 괄호를 채운다
                    out.append(open.pop());
                }
                default -> out.append(c);
            }
        }
        while (!open.isEmpty()) out.append(open.pop());
        return out.toString();
    }
}
