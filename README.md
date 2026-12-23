# Team Blackbox

대학생 팀 과제를 과제 안내문부터 최종 제출까지 한 흐름으로 관리하는 웹 서비스이다. AI 도우미가 계획과 문서 초안을 제안하고, 서비스 안의 활동 기록으로 팀원별 참여를 집계한다.

- 운영 서버: https://team-blackbox.duckdns.org (Amazon EC2, 시연 기간에만 운영한다)
- 2026 캡스톤 디자인 · 팀 손에 송잡고(송승준, 손정협, 손정효)

<p align="center">
  <img src="docs/images/screens/contribution.png" width="760" alt="팀원별 항목 참여 여부 화면">
</p>

## 목차

- [해결하려는 문제](#해결하려는-문제)
- [주요 기능](#주요-기능)
- [시스템 아키텍처](#시스템-아키텍처)
- [배포](#배포)
- [배포 구조 확장안](#배포-구조-확장안)
- [데이터 모델](#데이터-모델)
- [유즈케이스](#유즈케이스)
- [기술 스택](#기술-스택)
- [빠른 시작](#빠른-시작)
- [환경 변수](#환경-변수)
- [프로젝트 구조](#프로젝트-구조)
- [팀](#팀)
- [문서](#문서)

## 해결하려는 문제

| 기존 방식의 한계 | Team Blackbox의 방향 |
| --- | --- |
| 일반 협업 도구는 업무 관리 중심이다 | 과제 안내문으로 AI가 계획을 제안하고 사람이 채택한다 |
| 요구사항 충족, 검토, 최종 제출을 팀이 따로 관리한다 | 제출물, 요구사항, 검토를 연결하고 조건을 갖춘 파일만 최종본으로 확정한다 |
| 기여 근거가 대화 기록에 흩어지고 자기보고는 수정할 수 있다 | 서비스 안의 활동을 자동 기록하고 항목별로 집계한다 |

## 주요 기능

| 영역 | 핵심 요구사항 |
| --- | --- |
| 최종 제출물·검토 | 필수 요구사항을 충족하고 다른 팀원이 승인한 파일만 최종본 |
| 업무 | 완료는 담당자·요청자가 아닌 다른 팀원이 결과를 확인한 후 |
| 회의 | 참석과 결정사항이 기록과 업무로 이어짐 |
| AI 도우미 | AI는 제안만, 반영은 사람이 채택한 후 |
| 기록·알림 | 서비스 안의 활동을 자동 기록, 요청은 앱과 메일로 알림 |
| 계정·프로젝트 | 팀장·팀원·관찰자 역할, 끝난 프로젝트는 보관 |

### 최종본 확정

검토 회차마다 파일 버전 하나를 고정한다. 확정 시점에 서버가 필수 요구사항 충족, 최신 회차 승인, 미해결 피드백 0건을 다시 확인한다. 확정을 취소한 후 다시 확정하려면 새 회차의 승인이 필요하다.

<img src="docs/images/screens/final-confirm.png" width="760" alt="확정 전 확인 항목과 확정 버튼">

### 업무 결과 확인

업무는 수행, 팀원 확인, 완료 세 단계로 진행한다. 결과를 등록하고 확인을 요청하면 담당자와 요청자가 아닌 팀원이 확인해야 완료된다. 첨부가 필수인 업무는 파일을 먼저 업로드한다.

<img src="docs/images/screens/task-review.png" width="560" alt="결과 확인 요청과 대화·피드백">

### AI 도우미와 문서 초안

과제 안내문 기반 계획 수립부터 문서 초안 작성까지 일곱 가지 실행을 제공한다. 계획이나 초안처럼 반영할 내용은 제안 카드로 표시하고, 팀원이 채택해야 반영된다. 서버가 기록에서 확인할 수 없는 근거는 카드에서 제외한다. 문서 초안은 업무와 회의 기록을 근거로 장별로 작성하고, 기록에 없는 내용은 "[작성 필요]"로 표시한다. 채택하면 .docx 파일로 저장되고 검토 회차가 시작된다.

<img src="docs/images/screens/ai-draft-card.png" width="420" alt="문서 초안 제안 카드와 작성 필요 표시">

### 참여 현황과 알림

- 업무 완료, 회의 참석, 파일 업로드, 회의 할 일의 네 항목으로 참여 여부를 판정하고, 계산 당시의 기준 버전과 시각을 함께 저장한다. 검토·피드백 활동은 별도 건수로 집계한다(맨 위 화면).
- 업무 결과 확인, 최종 제출물 검토, 업무 마감(전날·당일·다음 날)을 앱 알림으로 알린다. 주소를 인증하고 수신에 동의한 사람에게는 메일도 발송한다.

## 시스템 아키텍처

외부 서비스와 DB는 서버의 포트(인터페이스)를 통해서만 연결한다.

![시스템 아키텍처(UML 컴포넌트)](docs/images/architecture-system.png)

AI 도우미의 실행 순서이다. 모델은 조회 도구 7개로 필요한 기록만 조회하고, 서버는 모델에 전송하는 이름을 가명으로 치환한다.

![AI 도우미 실행(UML 시퀀스)](docs/images/architecture-ai-agent.png)

## 배포

Amazon EC2 한 대의 Docker Engine에서 컨테이너 4개(nginx, frontend, backend, db)을 운영한다. 새 이미지로 교체하기 직전에 DB를 백업하여 서버에 최근 10개를 보관한다. DB 덤프와 업로드 파일을 1시간마다 Amazon S3에 백업하는 스크립트와 타이머는 작성하였으나 운영 서버에는 아직 적용하지 않았다. 아래 그림의 Amazon S3와 `ec2-backup-s3.sh`는 적용한 후의 구성이다.

![배포 아키텍처(UML 배포)](docs/images/deployment.png)

main에 병합하면 GitHub Actions가 검사 후 이미지를 GHCR에 푸시하고, 서버는 10분마다 새 이미지를 확인하여 반영한다. 이미지 빌드가 실패하면 서버는 이전 이미지를 유지한다.

![자동 배포 절차(UML 활동)](docs/images/deployment-pipeline.png)

절차와 명령은 [`docs/deploy-aws.md`](docs/deploy-aws.md)에 있다.

## 배포 구조 확장안

사용자가 늘어날 때 배포 구조를 변경하는 순서를 정리한 설계안이다. 1-4단계는 구현하지 않았으며, 현재 운영하는 구조는 위 [배포](#배포)의 그림이다.

현재는 서버 한 대가 중단되면 서비스 전체가 중단된다. 업로드 파일이 서버의 볼륨에 있고 예약 작업이 API와 같은 프로세스에서 실행되어, 서버 수만 늘려서는 해결되지 않는다. 따라서 애플리케이션을 먼저 변경한 후 인프라를 이전한다.

| 단계 | 변경 내용 | 결과 |
| --- | --- | --- |
| 1. 애플리케이션 준비 | 업로드 파일을 S3로 이전, backend를 api와 worker로 분리, DB 마이그레이션을 별도 작업으로 분리 | EC2 한 대를 유지하면서 API 서버를 여러 개로 늘릴 수 있는 상태 |
| 2. 관리형 데이터 서비스 | DB를 Amazon RDS로, 메일을 Amazon SES로, 비밀값을 Secrets Manager로 이전 | DB 장애 조치와 특정 시점 복구 |
| 3. Amazon ECS | Fargate 태스크로 실행, nginx 대신 ALB와 CloudFront 사용, 프론트엔드를 정적 파일로 빌드(동적 경로 처리 변경 필요) | API 서버 다중 배치와 자동 확장 |
| 4. Amazon EKS | Kubernetes로 이전, Argo CD로 배포 | 서비스가 커지거나 운영 인력이 생겼을 때의 선택지 |

<details>
<summary>단계별 배포 그림 4장</summary>

**1단계. 애플리케이션 준비**
![확장안 1단계 애플리케이션 준비(UML 배포)](docs/images/deployment-plan-1-app.png)

**2단계. 관리형 데이터 서비스**
![확장안 2단계 관리형 데이터 서비스(UML 배포)](docs/images/deployment-plan-2-managed-data.png)

**3단계. Amazon ECS**
![확장안 3단계 Amazon ECS(UML 배포)](docs/images/deployment-plan-3-ecs.png)

**4단계. Amazon EKS**
![확장안 4단계 Amazon EKS(UML 배포)](docs/images/deployment-plan-4-eks.png)

</details>

## 데이터 모델

현재 사용하는 테이블 34개를 기능 영역 6개로 나누어 작성한 ERD이다(IE 표기). 전체를 한 장에 담은 그림은 [`erd-full.svg`](docs/images/erd-full.svg)이다. 마이그레이션은 `backend/src/main/resources/db/migration`(Flyway V1-V42)에 있다.

<details>
<summary>영역별 ERD 6장</summary>

**사용자·프로젝트**
![ERD 사용자·프로젝트](docs/images/erd-1-user-project.png)

**제출물·과제 안내문**
![ERD 제출물·과제 안내문](docs/images/erd-2-deliverable-brief.png)

**검토·확정**
![ERD 검토·확정](docs/images/erd-3-review-confirm.png)

**업무·파일**
![ERD 업무·파일](docs/images/erd-4-task-file.png)

**회의·기여**
![ERD 회의·기여](docs/images/erd-5-meeting-contribution.png)

**AI·알림**
![ERD AI·알림](docs/images/erd-6-ai-notification.png)

</details>

## 유즈케이스

기능 영역별 UML 유즈케이스이다. 전체를 한 장에 담은 그림은 [`usecase-full.svg`](docs/images/usecase-full.svg)이다.

<details>
<summary>영역별 유즈케이스 6장</summary>

**계정·프로젝트**
![유즈케이스 계정·프로젝트](docs/images/usecase-1-account-project.png)

**기록·알림**
![유즈케이스 기록·알림](docs/images/usecase-2-activity-notification.png)

**최종 제출물·검토**
![유즈케이스 최종 제출물·검토](docs/images/usecase-3-deliverable-review.png)

**업무**
![유즈케이스 업무](docs/images/usecase-4-task.png)

**회의**
![유즈케이스 회의](docs/images/usecase-5-meeting.png)

**AI 도우미**
![유즈케이스 AI 도우미](docs/images/usecase-6-ai-agent.png)

</details>

## 기술 스택

| 영역 | 기술 |
| --- | --- |
| 프론트엔드 | TypeScript, Next.js 16, React 19, Tailwind CSS, Zustand |
| 백엔드 | Java 25, Spring Boot 4.1, Spring Security(JWT), Spring Data JPA, Flyway |
| AI | Spring AI 2.0(Tool Calling), Amazon Bedrock(Claude Haiku 4.5) |
| DB | PostgreSQL 16 |
| 운영 | Amazon EC2, Docker Compose, nginx, GitHub Actions, GHCR |
| 외부 연동 | Google Calendar API(OAuth 2.0), Gmail SMTP |

## 빠른 시작

사전 요구 사항: Docker, Docker Compose.

```bash
# 1) 환경 변수 준비. DB_PASSWORD, JWT_SECRET(32자 이상)을 입력한다
cp .env.example .env

# 2) 전체 스택 실행(db, backend, frontend, nginx)
docker compose up -d --build

# 3) https://localhost 접속(로컬은 자체 서명 인증서)
```

AI 도우미, 메일, Google Calendar는 키를 비워 두면 해당 기능만 비활성화되고 나머지는 정상 동작한다. 코드를 수정한 후에는 `up -d --build`로 다시 실행한다. 헬스 체크는 `GET /api/health`이다.

컨테이너를 다시 빌드하지 않고 개발하려면 터미널 세 개에서 실행한다(코드 수정이 즉시 반영된다).

```bash
docker compose -f docker-compose.db-only.yml up -d                  # DB만
cd backend && ./gradlew bootRun                                     # SPRING_DATASOURCE_USERNAME·PASSWORD, JWT_SECRET을 환경 변수로 지정한다
cd frontend && NEXT_DEV_BACKEND=http://localhost:8080 npm run dev   # 이 값이 없으면 화면의 /api 호출이 실패한다
```

- 백엔드는 CI와 같은 JDK 25로 실행한다. 기본 Java가 다르면 `JAVA_HOME`을 JDK 25로 지정한다.
- DB 사용자와 비밀번호는 `docker-compose.db-only.yml`에 정의된 값을 사용한다.
- 프론트엔드는 환경 변수 대신 `frontend/.env.example`을 `frontend/.env.local`로 복사해도 된다. PowerShell에서는 `$env:NEXT_DEV_BACKEND='http://localhost:8080'; npm run dev`로 실행한다.
- 파일 업로드를 사용하려면 백엔드에 `FILE_UPLOAD_DIR`을 저장소 밖의 폴더로 지정한다. 기본값 `/data/uploads`는 컨테이너 안의 경로라 로컬에서는 업로드가 실패한다.

## 환경 변수

전체 목록과 설명은 [`.env.example`](.env.example)에 있다.

| 변수 | 용도 |
| --- | --- |
| `DB_NAME`, `DB_USER`, `DB_PASSWORD` | PostgreSQL |
| `JWT_SECRET` | JWT 서명 키(32자 이상) |
| `APP_CORS_ORIGINS` | CORS 허용 origin(비우면 로컬 기본값) |
| `SPRING_AI_MODEL_CHAT` | AI 도우미 모델 공급자: `none`, `google-genai`, `bedrock-converse`, `openai`. `none`이면 AI 도우미만 비활성화된다 |
| `MAIL_ENABLED`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_RECIPIENT_ALLOWLIST` | 이메일 알림(Gmail SMTP). 허용 목록이 비어 있으면 발송하지 않는다 |
| `TASK_REMINDERS_ENABLED` | 업무 마감·우선순위 알림 |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `GOOGLE_REDIRECT_URI` | Google Calendar 연동 |

## 프로젝트 구조

```
blackbox/
├── backend/     Spring Boot (controller, service, agent, scheduler, entity, repository, security)
│   └── src/main/resources/db/migration/   Flyway V1-V42
├── frontend/    Next.js App Router
├── nginx/       리버스 프록시, TLS 설정
├── scripts/     서버 갱신·백업 스크립트
├── docs/        개발 계약·작업 문서, 배포 문서, README 그림(docs/images)
└── docker-compose*.yml
```

## 팀

| 이름 | 역할 | 담당 |
| --- | --- | --- |
| 송승준 | 팀장 | 최종 제출물·검토·확정, AI 도우미 서버, 이메일 발송 기반, 배포·DB |
| 손정협 | 백엔드 | 업무·피드백·회의, 기여도 집계, 알림 발송 |
| 손정효 | 프론트엔드 | 전체 화면과 사용자 흐름, 모바일 화면, 화면 검사 |

1학기(2026-03-30 – 06-08)에는 송병철 팀장을 포함한 4인이 시작했고, 2학기에 3인이 이어 개발했다.

## 문서

- 개발 기준: [`DEVELOPMENT.md`](DEVELOPMENT.md)
- 기능 계약: [`docs/team/CONTRACTS.md`](docs/team/CONTRACTS.md), 작업 흐름: [`docs/team/WORKFLOW.md`](docs/team/WORKFLOW.md), 담당: [`docs/team/OWNERSHIP.md`](docs/team/OWNERSHIP.md)
- 운영 서버 배포: [`docs/deploy-aws.md`](docs/deploy-aws.md), Docker: [`docs/docker.md`](docs/docker.md)
- 1학기 기획 자료: [`md/`](md/)
