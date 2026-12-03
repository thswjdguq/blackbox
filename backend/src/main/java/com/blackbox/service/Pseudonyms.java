package com.blackbox.service;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 외부 AI 호출 한 번(도우미 실행 하나, 회의·일정 요청 하나) 동안 쓰는 구성원 이름의 가명(K-30 5장·7장). 모델로 나가는 글의 실명을 "구성원1"처럼 바꾸고, 모델의 답에 나온 가명은 실명으로 되돌린다.
 * 저장된 이름과 똑같이 적힌 것만 바꾼다. 성을 뺀 이름이나 별명은 바꾸지 못한다(계약의 "바꾸지 못하는 것").
 */
public final class Pseudonyms {
    static final String PREFIX = "구성원";
    /** 띄어 쓴 "구성원 2명"은 가명이 아니다. 붙여 쓴 번호만 가명으로 본다 */
    private static final Pattern ALIAS = Pattern.compile(PREFIX + "(\\d+)");
    /** 한 글자 이름은 다른 낱말 속에서도 맞아 바꾸지 않는다 */
    private static final int MIN_LENGTH = 2;

    private final List<String> names;
    private final Pattern realNames;

    private Pseudonyms(List<String> names) {
        this.names = names;
        // 긴 이름부터 맞춰 "김민"이 "김민수"의 앞부분을 먼저 가져가지 않게 한다
        this.realNames = names.isEmpty() ? null : Pattern.compile(names.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .map(Pattern::quote).collect(Collectors.joining("|")));
    }

    /** 같은 이름은 한 가명이 된다. 번호는 이름 순서라 같은 프로젝트면 실행마다 같다 */
    public static Pseudonyms of(Collection<String> names) {
        return new Pseudonyms(names.stream().filter(Objects::nonNull).map(String::strip)
                .filter(n -> n.length() >= MIN_LENGTH).distinct().sorted().toList());
    }

    public String mask(String text) {
        if (text == null || realNames == null) return text;
        return realNames.matcher(text).replaceAll(m -> Matcher.quoteReplacement(PREFIX + (names.indexOf(m.group()) + 1)));
    }

    /** 없는 번호는 그대로 둔다. 모델이 쓴 "구성원9"가 실제 사람을 가리키지 않으면 아무 이름도 붙이지 않는다 */
    public String unmask(String text) {
        if (text == null || names.isEmpty()) return text;
        return ALIAS.matcher(text).replaceAll(m -> {
            int n;
            try { n = Integer.parseInt(m.group(1)); } catch (NumberFormatException tooLong) { return Matcher.quoteReplacement(m.group()); }
            return Matcher.quoteReplacement(n >= 1 && n <= names.size() ? names.get(n - 1) : m.group());
        });
    }
}
