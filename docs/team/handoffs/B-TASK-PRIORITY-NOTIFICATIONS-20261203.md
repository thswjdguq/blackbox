# B · 우선순위 앱 알림 연결

- 기준 main `a4d18162` / K-42 0.2 AGREED / Task B-TASK-PRIORITY-NOTIFICATIONS.
- 새로 생성한 HIGH·URGENT 업무와 높은 업무의 새 담당자는 기존 배정 알림과 함께 우선순위 앱 알림을 받는다. 생성에서 별도 상향 발행을 더하지 않아 한 요청에서 두 번 만들지 않는다.
- 업무 수정은 잠금·flush/refresh 후 이전/현재 우선순위를 비교한다. 현재 담당자 중 행위자·관찰자·탈퇴자는 제외한다. 같은 값·하향·설명만 저장은 무알림이다.
- 변경/배정 키는 기존 판정 모듈과 DB의 마이크로초 시각을 쓴다. 고유 제약으로 같은 저장 사건 재처리를 무시한다. 새 우선순위 두 종류는 메일 큐에 보내지 않는다.
- `app.task-reminders.enabled` 기본 false를 유지하고, 꺼져도 기존 배정 알림은 유지한다. 알 수 없는 값/null은 새 알림만 제외해 업무 저장을 실패시키지 않는다(A #260 검토 반영).

## 검사

- Java25 / Gradle9.8.2. 단위 6개 클래스 **77/77**, 실패·오류·건너뜀0: TaskPriorityNotificationTest(6), TaskPriorityNoticePolicyTest(21), NotificationServiceTest(11), NotificationPresentationFactoryTest(8), TaskAssignmentRegressionTest(22), TaskDeliverableTest(9).
- 기존 테스트 서버에 새로 만든 별도 DB `bb_b_k42_priority_20261203`에서 **17/17**, 실패·오류·건너뜀0: TaskPriorityNotificationDatabaseTest(9), NotificationDatabaseTest(8).
- 실제 TaskService 생성/수정/배정, 동일 담당자 재저장·새 사람·해제 후 재배정, DB 시각 키·재처리 중복, 확정 잠금, 역할 변경, 미지정, 알 수 없는 과거 값, 동시 상향 2요청, 변경과 앱 알림의 동반 롤백을 검사했다.
- 기존 알림의 페이지·읽음·프로젝트 접근·트랜잭션 검사를 함께 재실행했다. SMTP/외부 알림·점수는 대역이며 실제 브라우저·Gmail 수신 검사가 아니다.
- 첫 단위 검사 실행은 테스트가 존재하지 않는 Project.setArchived를 사용해 컴파일 단계에서 실패했다. 실제 선언인 setArchivedAt으로 고친 뒤 위 검사들이 통과했다.
- git diff --check 통과. SQL·A/C 제품 파일·운영 설정·비밀값·라이브러리는 변경하지 않았다. 기존 DB/볼륨을 초기화하지 않았다.

## 남은 일

- #271 추가 동의 API와 별개로 병합할 수 있는 앱 전용 부분이다. A 검토와 필수 전체 CI 후 작성자 외 병합이 필요하다.
- 날짜 스캔·마감 앱 알림 세 종류/메일 대기와 worker의 현재 조건 재확인은 후속 서버 연결이다. 이 PR로 마감 메일이 완성되거나 운영에서 켜졌다고 표시하지 않는다.
- C #266 실제 API 연결, 운영 활성화와 실제 수신은 각각 별도 확인한다. 점수 산식·감점은 변경하지 않았다.

## 12/4 리뷰 반영

- #272 A 선택 의견대로 앱 전용 종류 판정을 TaskPriorityNoticePolicy의 Kind 목록과 appOnly로 모았다. NotificationService에서 종류 문자열을 중복 열거하지 않는다.
- 새 판정 검사1건과 기존 검사들을 실행해 단위78건·실제 DB17건 총95건이 통과했다. 미지정/null/마감/기존 요청 종류는 앱 전용으로 잘못 분류하지 않는다.
