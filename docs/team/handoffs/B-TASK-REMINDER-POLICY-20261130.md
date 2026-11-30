# B · 마감·우선순위 알림 독립 규칙

- 최초 기준 main `790214c0`, 최신 동기화 main `04de02fe`. 계약 K-42 0.2 AGREED(#258)와 A V42·기본 꺼짐 설정(#265)이 병합됐다. 사용자 요청으로 진행한다.
- 작업서: [B-TASK-REMINDER-POLICY](../tasks/B-TASK-REMINDER-POLICY.md).

## 구현

`TaskReminderSchedule`은 Clock을 받아 Asia/Seoul 09시 이후의 전날/당일/초과 다음 날 사건만 반환한다. 날짜가 넘어가거나 기한/대상이 바뀌면 저장된 사건을 현재 발송 대상으로 보지 않는다. 키는 종류·업무·기한으로 고정되어 반복 스캔과 같은 기한으로의 되돌림이 새 사건을 만들지 않는다. 키를 다시 읽을 때는 종류·UUID·ISO 날짜와 전체 모양을 검증한다.

`TaskPriorityNoticePolicy`는 새 HIGH/URGENT와 실제 상향만 구분한다. 같은 값·하향·낮은 우선순위는 비운다. 새 담당자에게 보여 줄 현재의 높은 우선순위와, DB 마이크로초 시각을 사용한 변경/배정 키도 제공한다. 같은 순간의 시간대 표기가 달라도 같은 키다.

`TaskReminderConsentPolicy`는 서버 설정만 켜져도 기존 요청 메일의 수신 동의를 마감 메일로 확대하지 않도록 한다. 명시적 확인 버전과 현재 수신 설정, 사건보다 앞선 동의 시각을 요구한다. 모르는/이전 버전·꺼짐·누락된 시각·동의 전 사건은 제외한다. 인증·현재 담당·권한·허용 목록 검사와 별개의 추가 조건이며 이를 대신하지 않는다.

이 세 클래스는 Spring 빈이 아니며 기존 코드에서 호출하지 않는다. API·엔티티·기동 설정·SQL·스케줄러·발송 코드를 바꾸지 않았다. 아직 앱 알림이나 메일이 생기는 기능이 아니다.

## 검증

- Java25, Gradle9.8.2에서 `TaskReminderScheduleTest` **23/23**, `TaskPriorityNoticePolicyTest` **21/21**, `TaskReminderConsentPolicyTest` **13/13**. 합계 **57/57**, 실패/오류/건너뜀0. 처음 실행은 Gradle 사용자 캐시 접근 권한 때문에 시작하지 못했고, 정상 권한 환경에서 전체 세 클래스를 다시 실행해 성공했다.
- #258/#265 병합 뒤 main `04de02fe`를 일반 merge하고 같은 57건을 다시 실행해 모두 통과했다. 세 독립 구현 파일이 동기화 전과 동일한 것도 비교했다. V42의 실제 DB 검사는 A PR/필수 CI의 기록이며 이번 B 재실행은 DB 없는 단위 검사다.
- KST08:59:59.999999/09:00, Clock 자체의 시간대와 무관한 판정, 자정·연말·평년/윤일·월말, 날짜 없음/이틀 전후 제외, 키 재처리/사건 구별/변경 무효화와 형식 오류를 검사했다.
- 우선순위 신규·상향·동일·하향·새 배정, 시각 zone/마이크로초 정규화, 배정/변경 사건 구별을 검사했다.
- 이전/미지의 동의 버전, 수신/서버 꺼짐, 확대 동의 전후 마이크로초 경계, KST/UTC 동일 시각, 시각 누락·서버 재활성화·수신 재동의 후 과거 사건 제외를 검사했다. 설정 저장의 실제 DB 시각 보존과 DTO 응답 검사는 아직 하지 않았다.
- DB 중복 INSERT/잠금/롤백·현재 담당/보관/확정/인증/동의·worker SKIPPED는 이 규칙 검사와 다르며 아직 실행하지 않았다. 실제 DB/SMTP·유료 모델·브라우저·운영 활성화는 0회다.

```powershell
# JAVA_HOME과 Gradle Java를 팀 표준25로 지정한 환경에서 backend 폴더:
.\gradlew.bat test --tests com.blackbox.service.TaskReminderScheduleTest --tests com.blackbox.service.TaskPriorityNoticePolicyTest --tests com.blackbox.service.TaskReminderConsentPolicyTest --no-daemon
```

## 후속

K-42의 A/C 합의와 A V42/설정은 main에 반영됐다. 이 독립 구현은 A의 코드 검토와 최신 CI 뒤 작성자 외 병합을 받는다. B는 그 뒤 앱 발행·페이지 스캔·현재 대상/기한 재조회·발송 큐/worker·업무 저장·설정 DTO를 별도 PR로 연결한다. C의 #266은 실제 설정 API/발송 연결 확인 전 Draft이며 운영 활성화는 별도다.
