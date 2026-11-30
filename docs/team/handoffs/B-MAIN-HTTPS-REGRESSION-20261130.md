# B · main 고정 이미지 HTTPS 회귀 결과

## 범위와 환경

- 기준 main `7abb6ba40083caf3bea6be50fa0cf64e445a9906`(#243까지).
- 작업서: [B-MAIN-HTTPS-REGRESSION](../tasks/B-MAIN-HTTPS-REGRESSION.md).
- GHCR의 backend/frontend/nginx `main-7abb6ba`를 받아 세 이미지의 `org.opencontainers.image.revision`이 위 SHA와 같은지 확인했다. 소스를 따로 고쳐 빌드한 이미지가 아니다.
- Compose 프로젝트 `bmainhttps20261130`, HTTPS `https://localhost:21443`(loopback 공개), 새 PostgreSQL16 DB `bb_b_main_https`, 새 DB/업로드 볼륨. 기존 서버·시연/운영 DB·환경 파일은 사용하거나 재시작하지 않았다.
- `prod` 프로필, 저장소의 nginx SSL 설정 원본, 로컬 자체 서명 인증서, Java25/Node26 이미지. SMTP는 `MAIL_ENABLED=false`, AI는 `none`이며 실제 발송·외부 모델 호출은 0회다. 운영의 실제 비밀값·주소와는 다른 합성 설정이다.
- 빈 DB에서 Flyway 이력 40개가 모두 성공했고 최신은 V41이다. 기존 데이터 업그레이드 검사는 이번 실행에서 반복하지 않았다.

이미지 digest:

| 이미지 | digest |
| --- | --- |
| backend | `sha256:0f9ddcaefba80ca9d0be7aae1b4f2f9bf502ed4745168bd97f76caa701e684a1` |
| frontend | `sha256:3bdd0121eea8a5dbe144f26fb11b932baf01e19d2d0f3da2ea2914581376f499` |
| nginx | `sha256:c9d7d29ceb13dd3e2653acee792843ae303cd856bbfaa3aa2bdf47b2421481a2` |

## 결과

- 핵심 흐름: 실제 HTTPS 요청 **87회**, 상태·응답 내용 검사 **113개 통과**. 가입·준비 요청도 이 수에 포함되며 서로 다른 사용자 시나리오 113개라는 뜻은 아니다.
- 검증용 4개 컨테이너 재시작 뒤: 실제 HTTPS 요청 **7회**, 보존 검사 **13개 통과**.
- 4인 팀과 관찰자·비회원 합성 계정으로 수행했다. 합성 제출 기록만 남겼으며 실제 학교 시스템에 제출하지 않았다.

확인한 경로:

1. 가입과 HTTPS Secure/HttpOnly 쿠키, 프로필, 로그인 화면 HTML, 비로그인·다른 출처 요청 차단.
2. 초대 코드 참여, 관찰자 전환, 비회원·타 프로젝트 업무 ID 접근 차단, 관찰자 읽기/쓰기 경계.
3. 업무 배정 알림, 업무 피드백의 받은 목록/알림, 의견 요청·지정 수신자 답글·응답 완료·답글 알림.
4. 결과 파일 업로드, 완료 기준 없는 TODO의 확인 요청, 중복 요청의 멱등 응답과 알림 1건, 본인 승인 차단, 요청 취소·보완·재요청·타인 확인.
5. 파일 v1→v2, 제출물 검토 회차, 피드백 받은 목록/알림, 미해결 승인 차단, 해결 기록과 원 요청자 알림, 업로더 본인 승인/관찰자 쓰기 차단, 타인 승인·중복 승인.
6. 팀장만 최종 확정, 확정 뒤 업무 수정/삭제·피드백 재개 차단, 제출 기록, 한글 파일명과 SHA-256, 비로그인/비회원 다운로드 차단.
7. 기여도 관찰자 제외, 팀장 보관/해제, 보관 뒤 업무·대화·수동 재계산·신규 참여 차단 및 서버 오류 문장, 앱 알림 읽음 허용, 해제 뒤 새 업무 생성/수정/삭제.
8. 재시작 뒤 로그인·보관 시각·제출 기록·파일 해시·기여도 전체 스냅숏·앱 알림 보존, 보관 프로젝트 PDF 응답의 `%PDF-` 형식.

## 검사 준비에서 고친 것

첫 준비 실행은 스크립트가 답글 알림 타입을 `OPINION_REPLIED`로 잘못 적어 멈췄다. 실제 선언 `TASK_OPINION_REPLIED`로 고쳤다. 두 번째는 중복 완료 요청을 409로 가정해 멈췄다. 서버의 기존 멱등 응답(200)에 맞추고 실제 알림이 한 건인지 검사를 더했다. 제품 코드는 바꾸지 않았다. 최종 통과 수에 준비 실패 실행을 합산하지 않았다. 이 두 준비 실행의 합성 자료도 격리 DB에만 남아 있다.

재시작 뒤 PowerShell 상태 대기는 실패했지만 같은 시점 Node의 직접 HTTPS 요청은 200이었다. 대기 실패를 서비스 복구 실패로 확정하지 않고, 실제 검사와 같은 Node HTTPS 경로로 로그인·자료 보존을 다시 검사해 위 13개를 통과했다.

## 재실행과 한계

검사 파일은 `backend/src/test/scripts/verify-main-https.cjs`다. 동일 커밋의 이미지 세 개와 새 DB/업로드 볼륨, prod 프로필, `APP_CORS_ORIGINS`/`FRONTEND_BASE_URL=https://localhost:21443`, SMTP 꺼짐, AI none, nginx SSL 프록시가 있는 격리 환경을 준비한다. 설정 생성·인프라 변경은 이 PR에 포함하지 않는다.

```powershell
$env:BB_HTTPS_REGRESSION='synthetic-only'
$env:BB_REGRESSION_RESULT='<절대 경로의 로컬 결과 JSON>'
node backend/src/test/scripts/verify-main-https.cjs
# 해당 검증 환경만 재시작하고 /api/health가 다시 200이 된 뒤:
node backend/src/test/scripts/verify-main-https.cjs --persistence
```

실행마다 합성 계정·프로젝트를 새로 만들고 삭제하지 않는다. 스크립트는 loopback 21443만 사용하며 opt-in이 없으면 요청 전에 실패한다. 인증 토큰과 비밀번호를 결과 파일에 쓰지 않는다. 결과 JSON에는 합성 fixture와 점수 스냅숏이 들어가므로 저장소에 넣지 않는다.

실제 브라우저 조작·모바일·접근성·화면 콘솔, PDF의 시각적 가독성, 실제 Gmail·유료 AI·Discord, 동시 경합은 이번 검증 범위가 아니다. #245/#247 화면은 아직 Draft라 이 두 기능의 최종 UI 완료로 세지 않는다. SMTP가 켜진 운영 동일 설정의 전체 회귀 완료라고도 표현하지 않는다. A의 운영 팀원 수신, C의 화면 준비/통합 검수는 남는다.
