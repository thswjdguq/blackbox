# B · 마감·우선순위 알림 독립 규칙

- 기준 main `790214c0`, 계약 K-42 0.1 제안 #258. 사용자 요청으로 진행한다.
- 작업서: [B-TASK-REMINDER-POLICY](../tasks/B-TASK-REMINDER-POLICY.md).

## 구현

`TaskReminderSchedule`은 Clock을 받아 Asia/Seoul 09시 이후의 전날/당일/초과 다음 날 사건만 반환한다. 날짜가 넘어가거나 기한/대상이 바뀌면 저장된 사건을 현재 발송 대상으로 보지 않는다. 키는 종류·업무·기한으로 고정되어 반복 스캔과 같은 기한으로의 되돌림이 새 사건을 만들지 않는다. 키를 다시 읽을 때는 종류·UUID·ISO 날짜와 전체 모양을 검증한다.

`TaskPriorityNoticePolicy`는 새 HIGH/URGENT와 실제 상향만 구분한다. 같은 값·하향·낮은 우선순위는 비운다. 새 담당자에게 보여 줄 현재의 높은 우선순위와, DB 마이크로초 시각을 사용한 변경/배정 키도 제공한다. 같은 순간의 시간대 표기가 달라도 같은 키다.

이 두 클래스는 Spring 빈이 아니며 기존 코드에서 호출하지 않는다. API·엔티티·기동 설정·SQL·스케줄러·발송 코드를 바꾸지 않았다. 아직 앱 알림이나 메일이 생기는 기능이 아니다.

## 검증

- Java25, Gradle9.8.2에서 `TaskReminderScheduleTest` **23/23**, `TaskPriorityNoticePolicyTest` **21/21**. 합계 **44/44**, 실패/오류/건너뜀0.
- KST08:59:59.999999/09:00, Clock 자체의 시간대와 무관한 판정, 자정·연말·평년/윤일·월말, 날짜 없음/이틀 전후 제외, 키 재처리/사건 구별/변경 무효화와 형식 오류를 검사했다.
- 우선순위 신규·상향·동일·하향·새 배정, 시각 zone/마이크로초 정규화, 배정/변경 사건 구별을 검사했다.
- DB 중복 INSERT/잠금/롤백·현재 담당/보관/확정/인증/동의·worker SKIPPED는 이 규칙 검사와 다르며 아직 실행하지 않았다. 실제 DB/SMTP·유료 모델·브라우저·운영 활성화는 0회다.

```powershell
# JAVA_HOME과 Gradle Java를 팀 표준25로 지정한 환경에서 backend 폴더:
.\gradlew.bat test --tests com.blackbox.service.TaskReminderScheduleTest --tests com.blackbox.service.TaskPriorityNoticePolicyTest --no-daemon
```

## 후속

K-42에 A/C 확인이 필요하다. A는 실제 테이블 `user_notifications`와 `notification_email_outbox`의 type/대상 제약, 자동 마감 알림만의 null actor, 새 migration 번호와 기본 꺼짐 설정을 제공한다. B는 그 뒤 앱 발행·페이지 스캔·현재 대상/기한 재조회·발송 큐/worker와 업무 생성/수정/새 배정을 연결한다. C는 알림 종류 소비와 프로필 수신 범위 문구를 확인한다. 기존 스키마에 새 알림을 먼저 INSERT하거나 배포 설정을 켜지 않는다.
