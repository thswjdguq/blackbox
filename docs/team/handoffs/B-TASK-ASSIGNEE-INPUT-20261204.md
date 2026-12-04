# B · 담당자 목록 null 입력 오류 수정

- 기준 main `9c407dc8` / Task B-TASK-ASSIGNEE-INPUT / C의 #274 실제 서버 확인에서 발견한 기존 입력 오류다.
- 생성·배정 DTO의 UUID 목록 원소에 NotNull 검증을 추가했다. 생성 시 목록 전체 생략/null/빈 배열은 그대로 허용한다. 배정 변경의 목록 필수 조건은 기존대로다.
- @Valid를 거치지 않는 내부 서비스 호출도 빈 ID를 400으로 거절한다. 사용자 조회나 기존 배정 삭제 전에 검사하며, 잘못된 내부 생성은 트랜잭션 롤백으로 업무를 남기지 않는다.
- 유효한 UUID·중복 제거·비회원/관찰자 거절·빈 배열의 명시적 담당 해제를 유지한다. DB·API 필드·응답 형식·공통 예외 처리·A/C 파일·라이브러리는 변경하지 않았다.

## 검사

- Java25/Gradle9.8.2. 관련 단위/대역 MVC63건과 실제 JWT/MVC·PostgreSQL4건, 총67개 고유 검사 사례가 통과했다. 처음66건을 실행한 뒤 내부 호출 롤백 사례를 더해 DB4건을 재실행했다. 총67건을 한 번에 실행했다고 세지 않는다.
- TaskAssignmentRegressionTest23, TaskDeliverableTest9, TaskPriorityNotificationTest6, TaskPriorityNoticePolicyTest22, TaskAssigneeInputHttpTest3, TaskAssigneeInputDatabaseHttpTest4.
- HTTP에서 null 원소·혼합 목록·목록 전체 null/생략의 400, 생성의 선택 입력 유지, 내부 호출의 400/롤백, 기존 배정 보존과 유효 생성/해제를 확인했다.
- 새 전용 DB `bb_b_assignee_20261204`만 만들고 사용했다. 기존 개발/시연 DB·볼륨을 초기화하지 않았다. 메일·마감 기능은 껐고 SMTP는 대역이며 외부 AI를 호출하지 않았다.
- git diff --check 통과. 로컬 전체 백엔드·브라우저·실제 Gmail 검사는 수행하지 않았다. 필수 전체 CI와 A 검토는 PR에서 확인한다.

## 다음

- A가 기존 입력 계약의 검증 추가와 생성/배정 권한 회귀를 검토한다. 필수 CI와 작성자 외 승인 후 별도 병합한다.
- #274 마감 알림 PR과 독립적이며, 이 오류를 그 PR의 새 문제로 표시하지 않는다. C에게 재현 제보의 후속 PR을 알린다.
