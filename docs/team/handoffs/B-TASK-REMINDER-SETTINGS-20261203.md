# B · 마감 안내 추가 동의 설정 API

- 기준 main `29913648`, K-42 0.2 AGREED 4.1절. #269 B 2번과 C #266의 선행 작업이다.
- 기존 GET/PUT에 taskRemindersEnabled/taskReminderConsentRequired를 추가하고 선택 입력 acceptTaskReminders를 처리한다. true 외 생략/null/false는 추가 동의가 아니며 잘못된 JSON 자료형은 400이다.
- true는 서버 기능과 전체 이메일 수신이 켜진 경우에만 저장한다. 기존 CodedException으로 TASK_REMINDERS_UNAVAILABLE/TASK_REMINDERS_CONSENT_REQUIRES_ENABLED를 반환하며 저장 전에 거절한다.
- 기존 users 행 잠금 안에서 문구 버전과 시각을 저장한다. 추가 동의만 바꿀 때 enabled_at은 보존하고 DB 트리거가 정한 updated_at을 응답한다. 같은 동의 재요청은 UPDATE하지 않고, 옛 클라이언트로 껐다 켜도 K-42 버전을 내리지 않는다.
- GET·서버 설정 전환으로 동의/인증을 변경하지 않는다. 인증되지 않은 주소도 수신 의향은 선택할 수 있으나 실제 메일 자격 검사는 기존과 별도다.

## 직접 확인

- Java25/Gradle9.8.2. 단위·standalone MVC/JSON 6개 클래스 **52/52**, 실패/오류/건너뜀0.
- 새 전용 DB `bb_b_k42_settings_20261203`에서 실제 PostgreSQL 저장·트리거·동시 확인·롤백, JWT 인증과 전체 MVC/JSON 4개 클래스 **25/25**, 실패/오류/건너뜀0. 이 중 TaskReminderSettingsDatabaseHttpTest는 5건이다.
- 같은 값 재저장/조회에 따른 시각 보존, 추가 확인 시 최초 enabled_at 보존, 동시 확인의 최초 시각 보존, 옛 요청으로 재활성화해도 버전 보존, 다른 사용자 id 위조/비인증/입력 자료형/400 코드 회귀를 확인했다.
- 검사를 위해 꺼져 있던 Docker Desktop을 시작했다. 기존 restart 설정의 컨테이너도 함께 기동됐으며 기존 컨테이너를 수동으로 재생성하거나 기존 DB/볼륨을 초기화하지 않았다. DB는 새로 만든 위 이름만 검사에 사용했다.
- 검사 프로세스는 실제 메일 설정을 읽지 않았고 SMTP는 대역이며 AI는 none이다. 실제 브라우저·실제 Gmail 수신·운영 활성화 검사로 세지 않는다.

## 남은 연결

- C #266은 이 API의 실제 응답/오류와 연결한 뒤 Ready로 전환한다. B는 프론트 제품 파일을 수정하지 않았다.
- 마감 스캔·앱 INSERT/메일 대기·우선순위 이벤트·worker의 마감 자격 재확인은 별도 서버 연결 PR이다. 이 설정 API만으로 새 마감 메일이 발송되지는 않는다.
- A의 #260 검토 의견대로 업무 priority의 null/모르는 값은 새 알림에서 제외해 기존 업무 저장을 실패시키지 않도록 후속 연결한다.
- 운영의 TASK_REMINDERS_ENABLED를 켜는 일은 #269 정할 것2의 별도 결정이다. 이 작업에서 .env·운영 DB·마이그레이션·라이브러리·점수 산식은 변경하지 않았다.

## 12/4 리뷰 반영

- #271 A 선택 의견을 반영해 서비스 생성자를 실제 주입/시계 제어용 두 개로 줄였다. 항상 true인 confirmNotice 입력과 그에 따라 도달하지 않는 preserveNotice 분기도 제거했다. 외부 JSON 계약과 동의 저장 의미는 바꾸지 않았다.
- 기존 단위·JSON52건과 실제 DB/JWT·MVC25건, 총77건을 같은 전용 검사 DB에서 다시 실행해 모두 통과했다. SMTP는 대역이며 실제 발송은 없다.
