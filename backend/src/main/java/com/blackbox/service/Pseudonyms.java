package com.blackbox.service;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 외부 AI 요청 한 번(AI 에이전트 실행 하나, 회의·일정 요청 하나) 동안 쓰는 구성원 이름의 가명(K-30 5장·7장).
 * 보낼 글의 실명을 "구성원1"처럼 바꾸고, 응답의 가명을 실명으로 되돌린다.
 * 저장된 이름과 똑같이 적힌 것만 바꾼다. 성을 뺀 이름, 별명, 한 글자 이름은 바꾸지 못한다(계약의 "바꾸지 못하는 것").
 */
public final class Pseudonyms {
    static final String PREFIX = "구성원";
    /**
     * "구성원" 뒤에 붙여 쓴 번호. #이 없으면 우리가 붙인 가명이고, #이 있으면 원문에 있던 표기를 #을 하나 더해 보호한 것이다.
     * 띄어 쓴 "구성원 2명"은 해당하지 않는다
     */
    private static final Pattern ALIAS = Pattern.compile(PREFIX + "(#*)(\\d+)");
    /** 한 글자 이름은 다른 낱말 속에서도 맞아 바꾸지 않는다 */
    private static final int MIN_LENGTH = 2;

    private final List<String> names;
    /** 보낼 글에서 찾는 모양(실명, JSON 문자열 안에서 이스케이프된 실명) → 이름 번호(0부터) */
    private final Map<String, Integer> forms;
    private final Pattern realNames;

    private Pseudonyms(List<String> names) {
        this.names = names;
        this.forms = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            forms.putIfAbsent(names.get(i), i);
            forms.putIfAbsent(json(names.get(i)), i);
        }
        // 긴 모양부터 맞춰 "김민"이 "김민수"의 앞부분을 먼저 가져가지 않게 한다
        this.realNames = forms.isEmpty() ? null : Pattern.compile(forms.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(Collectors.joining("|")));
    }

    /** 같은 이름은 한 가명이 된다. 번호는 이름 순서라 같은 프로젝트면 요청마다 같다 */
    public static Pseudonyms of(Collection<String> names) {
        return new Pseudonyms(names.stream().filter(Objects::nonNull).map(String::strip)
                .filter(n -> n.length() >= MIN_LENGTH).distinct().sorted().toList());
    }

    /**
     * 실명을 가명으로 바꾼다. 글이 JSON이어도 이스케이프된 실명까지 찾고, 가명에는 특수 문자가 없어 JSON이 깨지지 않는다.
     * 원문에 이미 있던 "구성원N"(과 "구성원#N")은 #을 하나 더해 보낸다. 되돌릴 때 하나를 빼므로 원문이 글자 그대로 돌아오고,
     * 실제 사람의 이름으로 바뀌지도 않는다. 회의 결정사항 추출처럼 근거가 원문과 같아야 하는 검사가 깨지지 않는다
     */
    public String mask(String text) {
        if (text == null || realNames == null) return text;
        return names(ALIAS.matcher(text).replaceAll(m -> Matcher.quoteReplacement(PREFIX + "#" + m.group(1) + m.group(2))));
    }

    /**
     * 서버가 쓴 지시문용. 이름만 가명으로 바꾸고 "구성원N" 표기는 보호하지 않는다.
     * 지시문의 "구성원1"은 가명 형식을 알려 주는 예시라서, #을 붙여 보내면 모델이 "구성원#3"처럼 따라 써 실명으로 돌아오지 않는다
     */
    public String maskInstructions(String text) {
        if (text == null || realNames == null) return text;
        return names(text);
    }

    private String names(String text) {
        return realNames.matcher(text).replaceAll(m -> Matcher.quoteReplacement(PREFIX + (forms.get(m.group()) + 1)));
    }

    /** 글로 쓸 응답(화면의 글, 회의록 요약)의 가명을 실명으로 되돌린다 */
    public String unmask(String text) {
        return restore(text, Function.identity());
    }

    /** JSON으로 읽을 응답의 가명을 되돌린다. 가명은 JSON 문자열 안에 있으므로 실명을 이스케이프해 넣어 JSON이 깨지지 않게 한다 */
    public String unmaskJson(String text) {
        return restore(text, Pseudonyms::json);
    }

    /**
     * #이 붙은 표기는 #을 하나 빼 원문으로 돌린다. #이 없는 가명 중 없는 번호는 그대로 둔다.
     * 모델이 쓴 "구성원9"가 실제 사람을 가리키지 않으면 아무 이름도 붙이지 않는다
     */
    private String restore(String text, Function<String, String> form) {
        if (text == null || names.isEmpty()) return text;
        return ALIAS.matcher(text).replaceAll(m -> {
            if (!m.group(1).isEmpty()) return Matcher.quoteReplacement(PREFIX + m.group(1).substring(1) + m.group(2));
            int n;
            try { n = Integer.parseInt(m.group(2)); } catch (NumberFormatException tooLong) { return Matcher.quoteReplacement(m.group()); }
            return Matcher.quoteReplacement(n >= 1 && n <= names.size() ? form.apply(names.get(n - 1)) : m.group());
        });
    }

    /** JSON 문자열 값 안에서의 모양. 따옴표·역슬래시·제어 문자만 이스케이프한다(Jackson 기본 출력과 같다) */
    static String json(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> { if (c < 0x20) out.append(String.format("\\u%04x", (int) c)); else out.append(c); }
            }
        }
        return out.toString();
    }
}
