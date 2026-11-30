# B · main 이미지의 로컬 HTTPS 핵심 흐름 회귀

- 담당 B / 검토 A / 기준 main `7abb6ba40083caf3bea6be50fa0cf64e445a9906` / 2026-11-30.
- 요청: 사용자 PR 후속 처리, #203 B 전체 회귀 및 #231의 미수행 검증 확인 요청.
- 허용: B 회귀 검사 스크립트와 B 작업서·인수인계. A/C 구현·공통 설정은 읽기만 한다.
- 금지: 기존 migration·API·산식·라이브러리·운영 데이터·환경 비밀값 변경, 실제 Gmail·외부 모델 호출.
- 환경: GHCR `main-7abb6ba` 3개 이미지의 revision 라벨을 확인하고, 새 Compose 프로젝트·DB·업로드 볼륨·loopback HTTPS 21443에서 실행한다. 테스트 외 컨테이너는 재시작하지 않는다.
- 검사: 합성 계정으로 가입·참여·업무 배정·파일·의견/답글·완료 취소/보완/확인, 검토 피드백·해결·확정·제출 기록, 보관/해제 및 권한·프로젝트 경계·파일 보존.
- 완료 구분: 실제 HTTPS HTTP 검사와 브라우저 화면 검수, 실제 SMTP·유료 AI를 구별한다. 이 작업으로 브라우저 전체 흐름이나 실제 외부 발송을 완료 처리하지 않는다.
- 재실행: 격리 환경이 준비된 경우 아래 두 값을 함께 지정한다. 로컬 자체 서명 인증서는 이 스크립트의 고정 loopback 접속에서만 허용한다.

```powershell
$env:BB_HTTPS_REGRESSION='synthetic-only'
$env:BB_REGRESSION_RESULT='<절대 경로의 로컬 결과 JSON>'
node backend/src/test/scripts/verify-main-https.cjs
```

- #250 A 검토 후속: 결과 JSON에 고정 `baseCommit`을 쓰지 않는다. 실제 검사 이미지의 revision 확인은 실행 환경에서 수행하고 해당 실행의 인수인계에 기록한다. 과거 7abb6ba4 실행 이력은 그대로 보존한다.
- 결과: 핵심 HTTPS 요청87회/검사113개, 검증용 컨테이너 재시작 뒤 요청7회/검사13개 통과. 결과 경로 `BB_REGRESSION_RESULT`도 지정한다. [인수인계](../handoffs/B-MAIN-HTTPS-REGRESSION-20261130.md)에 환경·준비 실패·미검증 범위를 구분했다.
