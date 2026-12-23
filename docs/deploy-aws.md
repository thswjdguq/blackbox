# AWS 시연 서버 배포

팀이 사용하고 시연하는 운영 서버를 AWS 계정의 EC2에 배포하는 절차이다. 시연 시간에만 인스턴스를 실행하고 나머지 시간에는 중지한다.

개발 환경은 Ubuntu(WSL)이고 서버 운영체제는 Amazon Linux 2023이다. 명령마다 실행 위치(**PC**, **서버**, **콘솔**)를 표기한다.

## 1. 구성

| 항목 | 선택 | 이유 |
| --- | --- | --- |
| 서버 | EC2 t3.small 한 대(Amazon Linux 2023)에 `docker-compose.yml` + `docker-compose.prod.yml` (db, backend, frontend, nginx) | 팀이 평소 사용하는 구성과 동일하다 |
| DB | 같은 인스턴스의 PostgreSQL 컨테이너 | 이 계정의 RDS는 퍼블릭 액세스로만 생성할 수 있어 DB가 인터넷에 노출된다 |
| 업로드 파일 | 인스턴스의 Docker 볼륨 | S3로 이전하려면 서버 코드를 변경해야 한다 |
| 주소 | Elastic IP + 무료 DDNS 이름(DuckDNS) + Let's Encrypt 인증서 | 3장 |
| AI 기능 | Amazon Bedrock(OpenAI 호환 API의 주소와 키) | 회의록 요약과 AI 도우미가 같은 설정을 사용한다. 10장 |
| 이미지 | GitHub Actions가 빌드하여 GHCR에 푸시하고 서버가 내려받는다(7장) | 인스턴스 사양이 낮아 서버에서 빌드하기 어렵고, 액세스 키가 없어 외부에서 AWS의 레지스트리로 푸시할 수 없다 |

## 2. 계정의 제약(관리자 안내)

- 리전은 서울(ap-northeast-2)
- EC2는 t3 계열, t3.small까지. 사용 중 CPU나 메모리가 부족하면 관리자가 확인한 후 t3.medium으로 변경한다
- Elastic IP와 볼륨 증설은 직접 할 수 없다. 인스턴스를 생성한 후 관리자에게 요청한다
- 인스턴스 메타데이터의 응답 홉 제한은 기본이 2다. 변경하지 않는다
- 인스턴스를 생성한 후 인스턴스 프로필을 `SafeInstanceProfile-blackbox`로 변경한다
- 보안 그룹은 먼저 생성하고, 태그가 자동으로 추가된 후(3-5분) 인바운드 규칙을 편집한다. 인스턴스를 생성할 때는 "기존 보안 그룹 선택"으로 그 보안 그룹을 선택한다
- 액세스 키는 발급할 수 없다. 직접 생성한 리소스만 중지·시작·삭제할 수 있다

## 3. 주소

주소는 `https://team-blackbox.duckdns.org`이다.

- 이 계정으로는 도메인을 구입할 수 없다. DuckDNS에서 무료로 등록한 이름이 Elastic IP를 가리키도록 한 번 설정한다
- Elastic IP를 사용하므로 인스턴스를 중지한 후 다시 시작해도 IP가 유지된다. DuckDNS를 다시 설정할 필요가 없다
- 도메인 이름이 있어야 Let's Encrypt 인증서를 발급받을 수 있다. 인증서가 없으면 사용자의 휴대폰에 경고 화면이 먼저 표시된다

휴대폰의 모바일 데이터로 해당 주소에 접속되는지 확인한다.

## 4. 최초 1회: 인스턴스 생성(콘솔)

1. 보안 그룹을 생성한다(이름과 설명 입력). 태그가 추가되면 인바운드 규칙에 22(개발자의 SSH), 80·443(사용자의 접속)을 Anywhere-IPv4로 추가한다. DB 포트(5432)는 추가하지 않는다
2. 인스턴스를 생성한다
   - AMI: Amazon Linux 2023(기본값)
   - 타입: t3.small
   - 키 페어: 새로 생성한다. `.ppk`로 내려받았다면 PC에서 OpenSSH 형식으로 변환한다(아래). 키는 저장소에 커밋하지 않는다
   - 네트워크: "기존 보안 그룹 선택"으로 1에서 생성한 보안 그룹
   - 스토리지: 기본 8GB로 생성한 후 관리자에게 20GB 증설을 요청한다(8GB는 이미지 두 벌을 저장하기에 부족하다). 증설된 후 인스턴스를 시작하면 파티션과 파일 시스템은 Amazon Linux가 자동으로 확장한다
3. 생성한 후 작업 → 보안 → IAM 역할 수정에서 `SafeInstanceProfile-blackbox`를 선택한다. 이 역할은 서버가 AWS 서비스를 호출할 때 사용하며, 외부에서 서버로의 접속은 보안 그룹과 키 페어로 제어한다
4. 관리자에게 Elastic IP를 요청한다(요청 양식에 인스턴스 ID를 기재한다)

**PC**: 키를 WSL의 `~/.ssh`에 둔다. Windows 폴더(`/mnt/c/...`)에 두면 파일 권한 문제로 SSH가 키를 거부한다. 저장소 안에도 두지 않는다(`.ppk`는 `.gitignore`의 제외 대상이 아니다).

```bash
sudo apt install -y putty-tools                                      # .ppk를 내려받았을 때만
puttygen ~/.ssh/blackbox.ppk -O private-openssh -o ~/.ssh/blackbox.pem
chmod 600 ~/.ssh/blackbox.pem
ssh -i ~/.ssh/blackbox.pem ec2-user@<Elastic IP> 'echo 접속됨'
```

## 5. 최초 1회: 서버 준비

**PC**: 서버 준비 스크립트를 서버에서 실행한다. Docker·git·Compose 설치, 컨테이너 로그 크기 제한, 스왑 1GB 설정, 저장소 clone, `.env` 생성을 수행한다. `.env`의 DB 비밀번호와 JWT 비밀값은 서버에서 새로 생성하고 화면에 출력하지 않는다. 여러 번 실행해도 된다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@<Elastic IP> 'bash -s -- <배포 설정을 내려받을 브랜치>' < scripts/ec2-setup-al2023.sh
```

브랜치를 지정하지 않으면 main을 사용한다. 실행이 끝나면 인스턴스 유형, 프로필, 메모리, 디스크, `.env`에 비어 있는 항목이 출력된다. Amazon Linux의 저장소에는 Compose 플러그인이 없어 GitHub 릴리스에서 내려받는다.

### 주소(DuckDNS)

**브라우저**: duckdns.org에서 이름을 등록하고, 해당 이름의 IP 입력란에 Elastic IP를 입력하여 저장한다.

### 인증서(Let's Encrypt)

**PC**: 80 포트를 사용하므로 스택을 실행하기 전에 수행한다. 인증서는 90일 동안 유효하다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@<Elastic IP> "sudo docker run --rm -p 80:80 -v /etc/letsencrypt:/etc/letsencrypt certbot/certbot certonly --standalone -n --agree-tos --register-unsafely-without-email -d <이름>.duckdns.org && sudo docker rmi certbot/certbot"
ssh -i ~/.ssh/blackbox.pem ec2-user@<Elastic IP> "cd ~/blackbox && sudo cp -L /etc/letsencrypt/live/<이름>.duckdns.org/fullchain.pem ssl/server.crt && sudo cp -L /etc/letsencrypt/live/<이름>.duckdns.org/privkey.pem ssl/server.key && sudo chown ec2-user ssl/server.crt ssl/server.key && chmod 600 ssl/server.key"
```

만료 알림 메일을 받으려면 `--register-unsafely-without-email` 대신 `-m <이메일>`을 지정한다. 90일 이후에도 사용하려면 스택을 중지하고 같은 명령으로 다시 발급받는다.

### 환경 변수(`.env`)

**PC**: 준비 스크립트가 생성한 `.env`에 접속 주소를 입력한다. 개발용 `.env`를 복사하지 않는다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@<Elastic IP> "cd ~/blackbox && sed -i 's#^APP_CORS_ORIGINS=.*#APP_CORS_ORIGINS=https://<이름>.duckdns.org#; s#^FRONTEND_BASE_URL=.*#FRONTEND_BASE_URL=https://<이름>.duckdns.org#' .env"
```

`APP_CORS_ORIGINS`가 비어 있으면 스택이 실행되지 않는다. 입력한 주소가 아닌 출처의 요청에는 403을 반환한다. IP로 직접 접속하면 로그인되지 않는 것이 정상이다.

LLM 키와 주소는 10장에 따라 입력한다. 이 PC의 `.env`에 이미 있다면 값을 화면에 출력하지 않고 전송할 수 있다.

```bash
grep -E '^(OPENAI_API_KEY|LLM_BASE_URL)=' .env | ssh -i ~/.ssh/blackbox.pem ec2-user@<Elastic IP> 'cd ~/blackbox && while IFS= read -r l; do k=${l%%=*}; sed -i "/^$k=/d" .env; echo "$l" >> .env; done && chmod 600 .env'
```

## 6. 접속 방법

| 대상 | 방법 | 개방된 포트 |
| --- | --- | --- |
| 사용자 | `https://team-blackbox.duckdns.org` | 보안 그룹의 80, 443 |
| 개발자 | SSH(키). 비밀번호 접속은 비활성화되어 있다 | 보안 그룹의 22 |
| 개발자의 DB 접속 | SSH 터널 | 없음. 5432는 서버 안(127.0.0.1)에서만 열린다 |

### 팀원의 SSH

키 파일을 공유하지 않는다. 팀원이 각자의 PC에서 키를 생성하고 공개 키(`.pub`)만 전달한다. 접속 권한을 회수하려면 `authorized_keys`에서 해당 줄을 삭제한다.

```bash
ssh-keygen -t ed25519 -f ~/.ssh/blackbox-aws               # 팀원의 PC. blackbox-aws.pub의 한 줄을 전달한다
echo '<전달받은 공개 키 한 줄>' >> ~/.ssh/authorized_keys        # 서버
ssh -i ~/.ssh/blackbox-aws ec2-user@team-blackbox.duckdns.org   # 팀원의 PC
```

### DB

**PC**: 터널을 연결한 상태에서 `localhost:15432`로 접속한다. DBeaver는 연결 설정의 SSH 탭에 같은 값을 입력한다. 계정과 비밀번호는 서버 `.env`의 `DB_USER`, `DB_PASSWORD`이다.

```bash
ssh -i ~/.ssh/blackbox.pem -N -L 15432:127.0.0.1:5432 ec2-user@team-blackbox.duckdns.org
psql -h localhost -p 15432 -U blackbox blackbox_db       # 다른 창에서
```

서버 안에서는 `docker exec -it blackbox_db psql -U blackbox -d blackbox_db`를 실행한다.

## 7. 배포와 갱신

배포 설정(compose, nginx, 스크립트)과 이미지는 별도로 갱신된다. 서버의 저장소는 항상 배포 설정이 있는 브랜치(`.env`의 `CONFIG_BRANCH`, 기본 main)를 유지하고, 어느 브랜치의 코드를 실행할지는 이미지 태그로 선택한다. 서버 저장소를 시연 브랜치로 전환하면 해당 브랜치의 이전 compose 파일이 적용되어 다음 `up`에서 서비스 장애가 발생한다.

### 자동 갱신(서버)

GitHub Actions(`.github/workflows/images.yml`)가 이미지를 빌드하여 GitHub Container Registry(GHCR)에 푸시하고, 서버의 타이머가 이를 내려받는다. GitHub가 서버에 접속하지 않으므로 서버 키를 GitHub에 두지 않는다.

| 시점 | 동작 |
| --- | --- |
| PR이 main에 병합되고 main에서 CI가 성공했을 때 | `main`과 `main-<커밋>` 이미지를 빌드한다(PR의 CI는 병합 전에 실행된다) |
| 수동 실행(Actions 화면의 Run workflow) | 선택한 브랜치의 이미지를 빌드한다 |
| 서버: 부팅 2분 후, 실행 중 10분마다, 매일 06:00(한국 시간), 수동 실행 시 | `scripts/ec2-update.sh`가 설정을 내려받고, 새 이미지가 있으면 DB를 백업하고 컨테이너를 교체한 후 상태를 확인한다. 상태 확인에 실패하면 이전 이미지로 롤백한다. 새 이미지가 없으면 몇 초 안에 종료된다 |

서버가 중지된 동안 병합된 변경은 서버를 시작할 때 한 번에 반영된다. 서버가 실행 중이면 병합 후 CI(약 2분)와 이미지 빌드(약 2분 30초)가 끝나고 10분 안에 반영된다.

서버 `.env`에서 설정한다.

```bash
IMAGE_REPO=ghcr.io/thswjdguq/   # 비우면 레지스트리에서 내려받지 않는다(PC에서 전송한 이미지를 사용)
IMAGE_TAG=main                  # 브랜치 이름이면 새 이미지를 따라간다. main-1a2b3c4처럼 커밋을 포함하면 고정된다
CONFIG_BRANCH=main
COMPOSE_FILE=docker-compose.yml:docker-compose.prod.yml   # 서버 전용 override가 있으면 :로 구분하여 추가한다
```

`COMPOSE_FILE`이 없는 `.env`(서버 준비 스크립트로 이 줄이 추가되기 전에 구성한 서버)에는 위 줄을 추가한다. 자동 갱신 스크립트는 이 값이 없으면 같은 두 파일을 사용한다.

- 최초 1회 레지스트리의 패키지를 공개로 변경한다(저장소 관리자: GitHub의 Packages → 패키지 설정 → Change visibility). 비공개로 두면 서버가 내려받지 못한다
- 시연 직전처럼 변경되면 안 될 때는 커밋이 포함된 태그로 고정한다(예: `IMAGE_TAG=main-1a2b3c4`). 확인을 마친 새 커밋을 반영할 때만 태그를 해당 커밋으로 변경하고 `sudo systemctl start blackbox-update`를 실행한다
- 다른 브랜치의 이미지를 실행하던 서버를 main으로 전환할 때는 **새 DB로 실행하지 않는다.** 브랜치마다 마이그레이션 이력이 달라 기존 DB를 그대로 사용할 수 없고, 새 DB로 실행하면 그동안 축적된 프로젝트와 파일이 화면에서 사라진다(볼륨은 남지만 보이지 않는다). 순서는 다음과 같다
  1. 기존 DB와 업로드 파일을 백업한다(8장)
  2. main 이미지로 새 DB를 생성하고 기존 DB의 데이터를 이관한다
  3. 이관한 DB로 프로젝트·업무·제출물이 표시되는지, 파일이 다운로드되는지 확인한다
  4. 확인한 후 `.env`의 `IMAGE_TAG`를 main으로 변경한다

  Flyway 이력을 임의로 수정하거나(`repair`, 이력 행 교체) 볼륨을 삭제하는 방식으로 해결하지 않는다.
- 자동 백업은 `~/blackbox-backups/auto-*.dump`에 최근 10개를 보관한다
- 자동 롤백은 이미지만 되돌리고 DB는 되돌리지 않는다. 새 이미지가 마이그레이션을 먼저 적용했다면 이전 이미지가 새 스키마에서 실행된다. 이전 이미지는 오류 없이 기동할 수 있으므로 상태 확인 결과만으로 정상이라고 판단하지 않는다. 문제가 있으면 교체 직전의 자동 백업(`auto-*.dump` 가운데 가장 최근 것)으로 아래 "DB 되돌리기" 절차를 따른다
- 교체 후 상태 확인에 실패하여 롤백한 이미지는 `~/blackbox-backups/.failed-images`에 기록하고, 같은 이미지는 다시 적용하지 않는다. 새 커밋의 이미지가 등록되면 다시 시도한다
- 내려받은 설정 브랜치가 배포용 설정이 아니면(compose가 선택한 이미지가 `.env`와 다르면) 내려받기 전으로 되돌리고 아무것도 변경하지 않는다
- 브랜치 태그(`IMAGE_TAG=main`)를 사용하면 내려받은 이미지의 커밋(`org.opencontainers.image.revision` 라벨)이 내려받은 설정의 커밋과 같을 때만 실행한다. 다르면 이미지 빌드가 아직 완료되지 않은 것이므로 설정을 내려받기 전으로 되돌리고 이번 회차에는 변경하지 않는다. 다음 10분 주기 갱신에서 다시 확인한다. 이 검사는 설정과 이미지가 함께 변경되는 PR을 병합한 직후 몇 분 동안 이전 이미지가 새 설정으로 실행되는 것을 방지한다. 라벨이 없는 이전 이미지와 커밋으로 고정한 태그에는 적용하지 않는다
- 10분을 기다리지 않고 즉시 반영하려면 이미지 빌드가 완료된 후 서버에서 `sudo systemctl start blackbox-update`를 실행한다
- 기록: `journalctl -u blackbox-update --since today`. 다음 실행: `systemctl list-timers blackbox-update.timer`
- 실행 시각을 변경하려면 `scripts/systemd/blackbox-update.timer`의 `OnCalendar`를 수정한다. 자동 갱신을 비활성화하려면 `sudo systemctl disable --now blackbox-update.timer`

최초 1회 타이머를 설치한다(서버 준비 스크립트도 설치한다).

```bash
cd ~/blackbox && sudo cp scripts/systemd/blackbox-update.service scripts/systemd/blackbox-update.timer /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now blackbox-update.timer
```

### DB 되돌리기(서버)

`pg_restore --clean`은 사용하지 않는다. 백업 이후의 마이그레이션이 생성한 외래 키 때문에 실패한다. 현재 DB는 이름을 변경하여 보존하고, 새 DB에 백업을 복원한다. 원인을 확인한 후 보존한 DB는 삭제해도 된다.

```bash
docker compose stop nginx frontend backend
```

```bash
docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d postgres -v ON_ERROR_STOP=1 -c "ALTER DATABASE \"$POSTGRES_DB\" RENAME TO failed_$(date +%Y%m%d%H%M)" -c "CREATE DATABASE \"$POSTGRES_DB\""'
```

```bash
docker compose exec -T db sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --single-transaction --exit-on-error' < ~/blackbox-backups/<되돌릴 백업>.dump
```

### 이미지 빌드와 전송(PC)

레지스트리를 사용하지 않을 때의 방법이다(`IMAGE_REPO`가 비어 있는 서버).

배포할 브랜치를 별도 폴더(worktree)에 체크아웃하여 빌드한다. 현재 작업 중인 폴더의 브랜치는 변경하지 않는다. 태그에는 브랜치와 커밋을 표기한다(예: `feat-db84780`). 서버에서 `docker ps`만으로 실행 중인 코드를 확인할 수 있다.

```bash
git fetch origin && git worktree add --detach ../blackbox-build origin/<배포할 브랜치>
cd ../blackbox-build
T=<브랜치를 알 수 있는 이름>-$(git rev-parse --short=7 HEAD)
docker build -t blackbox-backend:$T backend && docker build -t blackbox-frontend:$T frontend && docker build -t blackbox-nginx:$T nginx
docker save blackbox-backend:$T blackbox-frontend:$T blackbox-nginx:$T | gzip | ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'gunzip | docker load'
cd - && git worktree remove ../blackbox-build
```

압축한 크기는 약 220MB이고 전송에 약 30초가 소요된다.

### 임시 스택으로 사전 확인(서버, PC)

시연 DB에 확인용 데이터가 남지 않도록, 새 이미지는 임시 프로젝트 이름으로 먼저 실행하여 확인한 후 삭제한다.

```bash
# 서버: 실행 중인 스택을 중지하고(볼륨은 유지된다) 임시 이름으로 실행한다
cd ~/blackbox && git pull
docker compose -f docker-compose.yml -f docker-compose.prod.yml down
printf 'COMPOSE_PROJECT_NAME=blackbox-check\nIMAGE_TAG=<태그>\n' > check.env
docker compose --env-file .env --env-file check.env -f docker-compose.yml -f docker-compose.prod.yml up -d
```

```bash
# PC: 가입, 파일, 회의록 요약, AI 질문의 스트리밍까지 확인한다
ALLOW_TEST_DATA=1 bash scripts/ec2-check.sh https://team-blackbox.duckdns.org
```

```bash
# 서버: 임시 스택과 그 볼륨만 삭제한다
docker compose --env-file .env --env-file check.env -f docker-compose.yml -f docker-compose.prod.yml down
docker volume rm blackbox-check_pgdata blackbox-check_uploads && rm check.env
```

### 운영 스택 교체(서버)

`.env`의 `IMAGE_TAG`를 새 태그로 변경하고 실행한다. DB 마이그레이션은 서버가 기동할 때 적용된다. 이전 이미지는 삭제하여 디스크 공간을 확보한다.

```bash
cd ~/blackbox && sed -i 's#^IMAGE_TAG=.*#IMAGE_TAG=<태그>#' .env
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d
docker image prune -a -f      # 컨테이너가 사용하지 않는 이미지를 삭제한다
```

서버에서는 빌드하지 않는다. 해당 태그의 이미지가 서버에 없으면 실행하지 않고 오류(`pull access denied`)로 중단된다. 이 경우 이미지를 다시 전송한다.

### main에 병합되지 않은 브랜치를 배포할 때

해당 브랜치의 이미지를 실행한 DB에는 그 브랜치의 마이그레이션 이력이 남는다. main의 이미지가 같은 DB를 사용하면 이력이 달라 서버가 기동하지 않을 수 있다. 두 환경을 다음과 같이 분리한다.

- 서버 `.env`에 `COMPOSE_PROJECT_NAME=<브랜치를 알 수 있는 이름>`을 입력한다. DB와 업로드 볼륨이 해당 이름으로 별도 생성된다. 이 값을 삭제하면 main용 볼륨(`blackbox_*`)을 사용한다
- 컨테이너 이름은 같으므로 다른 스택을 실행하기 전에 실행 중인 스택을 `docker compose ... down`으로 중지한다(볼륨은 유지된다)
- 해당 브랜치에만 필요한 설정은 이 저장소의 compose 파일을 수정하지 않고, 서버에 override 파일을 추가하여 `-f`로 지정한다

`docker compose down -v`는 DB와 업로드 파일을 삭제하므로 사용하지 않는다.

## 8. 백업과 복원

백업은 세 곳에 보관한다.

| 백업 | 시점 | 위치 |
| --- | --- | --- |
| 자동 갱신의 DB 덤프 | 이미지 교체 직전(7장) | 서버 `~/blackbox-backups/auto-*.dump`, 최근 10개 |
| S3 백업(DB 덤프와 업로드) | 서버 부팅 10분 후, 이후 1시간마다 | `s3://blackbox-backups-bucket/backups/<날짜-시각-실행값>/`, 14일 보관 |
| PC 백업 | 필요할 때 수동 실행(아래) | PC `~/blackbox-backups` |

서버 디스크(EBS)가 유실되면 서버의 덤프도 함께 유실되므로, 서버 외부에 보관하는 S3 백업을 기본으로 한다. **S3 백업은 운영 서버에 아직 적용하지 않았다.** 아래 "서버 설정"을 실행해야 동작한다.

### S3 백업(서버)

`scripts/ec2-backup-s3.sh`가 DB 덤프와 업로드 볼륨 압축본을 서버의 임시 폴더(권한 700)에 생성하여 S3에 업로드한 후 임시 파일을 삭제한다. 각 파일은 생성이 완료된 것만 업로드한다. 두 파일을 업로드한 후 두 파일의 SHA-256을 기록한 `MANIFEST.sha256`을 마지막으로 업로드한다. **`MANIFEST.sha256`이 있는 폴더만 완성된 백업이다.** 폴더 이름은 `<날짜-시각-실행값>`(예: `20261119-120000-3fa91c0e`)이다. 실행마다 무작위 값 8자리를 추가하여, 같은 초에 다시 실행해도 완성된 기존 백업을 덮어쓰지 않는다. 시각이 앞에 있어 이름순 정렬이 시간순과 같다. 중간에 업로드가 실패한 폴더(예: `db.dump`만 있음)는 서버에 삭제 권한이 없어 그대로 남고, 수명 주기 규칙이 14일 후 삭제한다. 자동 갱신과 같은 잠금을 사용하므로 이미지 교체 중에는 대기한다. 실패하면 서비스에는 영향을 주지 않고 로그만 남긴다(`journalctl -u blackbox-backup`). 스크립트의 회귀 검사는 `bash scripts/test-ec2-backup-s3.sh`이며 CI에서도 실행한다.

**버킷(콘솔, 최초 1회)**: 이름 `blackbox-backups-bucket`(계정 규칙상 `blackbox`로 시작), 서울 리전. 퍼블릭 액세스 모두 차단, 객체 소유권은 버킷 소유자 강제, 기본 암호화 SSE-S3, 버전 관리 비활성화. 수명 주기 규칙(`expire-backups-14d`, 접두사 필터 `backups/`)으로 현재 버전을 14일 후 만료하고, 완료되지 않은 멀티파트 업로드를 1일 후 삭제한다. CLI는 8MB가 넘는 파일을 멀티파트로 업로드하는데, 서버 역할에 `AbortMultipartUpload` 권한이 없어 실패한 업로드의 조각을 이 규칙으로 삭제한다. 스토리지 클래스 전환은 사용하지 않는다(보관 기간이 14일이므로 최소 보관 기간과 전환 비용 때문에 오히려 불리하다).

**권한**: 이 계정은 액세스 키가 없어 서버의 EC2 역할(`SafeRole-blackbox`)로 업로드한다. 역할 정책 대신 버킷 정책으로 이 역할에 `backups/` 하위의 목록 조회·업로드·다운로드만 허용하고, 삭제 권한은 부여하지 않는다(서버에 문제가 발생해도 백업을 삭제할 수 없다). HTTPS가 아닌 요청은 거부한다.

```json
{
  "Version": "2012-10-17",
  "Statement": [
    { "Sid": "ServerListsBackups", "Effect": "Allow",
      "Principal": { "AWS": "arn:aws:iam::<계정 ID>:role/SafeRole-blackbox" },
      "Action": "s3:ListBucket", "Resource": "arn:aws:s3:::blackbox-backups-bucket",
      "Condition": { "StringLike": { "s3:prefix": ["backups/", "backups/*"] } } },
    { "Sid": "ServerWritesAndReadsBackups", "Effect": "Allow",
      "Principal": { "AWS": "arn:aws:iam::<계정 ID>:role/SafeRole-blackbox" },
      "Action": ["s3:PutObject", "s3:GetObject"], "Resource": "arn:aws:s3:::blackbox-backups-bucket/backups/*" },
    { "Sid": "DenyInsecureTransport", "Effect": "Deny", "Principal": "*", "Action": "s3:*",
      "Resource": ["arn:aws:s3:::blackbox-backups-bucket", "arn:aws:s3:::blackbox-backups-bucket/*"],
      "Condition": { "Bool": { "aws:SecureTransport": "false" } } }
  ]
}
```

계정 ID와 역할 이름은 서버에서 `aws sts get-caller-identity --query Arn --output text`로 확인한다(`assumed-role/<역할>/<인스턴스>` 중 역할 부분).

**서버 설정(최초 1회)**: `.env`에 위치를 입력하고 타이머를 활성화한다. 5장의 준비 스크립트로 새로 구성한 서버는 타이머가 이미 활성화되어 있고 `.env`에 빈 `BACKUP_S3_URI=`가 있다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'cd ~/blackbox && (grep -q "^BACKUP_S3_URI=" .env && sed -i "s#^BACKUP_S3_URI=.*#BACKUP_S3_URI=s3://blackbox-backups-bucket/backups#" .env || echo "BACKUP_S3_URI=s3://blackbox-backups-bucket/backups" >> .env)'
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'sudo cp ~/blackbox/scripts/systemd/blackbox-backup.service ~/blackbox/scripts/systemd/blackbox-backup.timer /etc/systemd/system/ && sudo systemctl daemon-reload && sudo systemctl enable -q --now blackbox-backup.timer'
```

**확인과 수동 실행**: 서버를 중지하기 직전에 수동으로 한 번 실행하여 마지막 상태를 백업한다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'sudo systemctl start blackbox-backup && journalctl -u blackbox-backup -n 3 --no-pager'
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'aws s3 ls --recursive s3://blackbox-backups-bucket/backups/ | grep MANIFEST.sha256 | tail -3'
```

**S3에서 되돌리기(서버)**: 완성된 백업만 사용한다. 먼저 `MANIFEST.sha256`이 있는 폴더를 선택하고(위 확인 명령), 해당 폴더를 서버의 `~/restore`로 내려받은 후 체크섬을 확인한다. 세 파일이 모두 있고 `sha256sum -c`가 두 파일 모두 `OK`일 때만 다음 단계로 진행한다. 하나라도 없거나 다르면 해당 폴더는 사용하지 않고 그 이전의 완성된 폴더를 선택한다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'rm -rf ~/restore && mkdir -m 700 ~/restore && aws s3 cp --recursive s3://blackbox-backups-bucket/backups/<날짜-시각-실행값>/ ~/restore/ && cd ~/restore && ls && sha256sum -c MANIFEST.sha256'
```

확인이 완료되면 아래 순서로 복원한다. 업로드 파일을 먼저 복원하고, backend를 중지한 상태에서 DB를 복원한 후 다시 시작한다. 백업 이후에 새 마이그레이션이 적용되었으면 `--clean`은 실패하므로 7장의 "DB 되돌리기" 절차를 따른다. 파일은 서버의 `~/restore`에서 읽는다(명령 전체를 따옴표로 감싸 서버에서 실행한다).

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'docker exec -i blackbox_backend tar xzf - -C /data/uploads < ~/restore/uploads.tar.gz'
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'cd ~/blackbox && docker compose stop backend'
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'docker exec -i blackbox_db pg_restore -U blackbox -d blackbox_db --clean --if-exists < ~/restore/db.dump'
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'cd ~/blackbox && docker compose start backend'
```

내려받은 사본에는 계정 정보가 있으므로 복원한 후 삭제한다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'rm -rf ~/restore'
```

### PC 백업과 되돌리기

시연 데이터를 입력한 후와 같이 PC에도 별도로 보관해야 할 때 내려받는다. 백업 파일은 저장소 외부(`~/blackbox-backups`)에 둔다.

```bash
mkdir -p ~/blackbox-backups && D=$(date +%Y%m%d-%H%M)
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'docker exec blackbox_db pg_dump -U blackbox -d blackbox_db -Fc' > ~/blackbox-backups/db-$D.dump
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'docker exec blackbox_backend tar czf - -C /data/uploads .' > ~/blackbox-backups/uploads-$D.tgz
```

복원할 때는 업로드 파일을 먼저 복원하고, backend를 중지한 상태에서 DB를 복원한 후 다시 시작한다. 복원하면 백업에 있는 테이블의 내용이 백업 시점으로 돌아간다. 백업 이후에 새 마이그레이션이 적용되었으면 아래 명령의 `--clean`은 실패한다. 이 경우 7장의 "DB 되돌리기" 절차를 따른다.

```bash
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'docker exec -i blackbox_backend tar xzf - -C /data/uploads' < ~/blackbox-backups/uploads-<시각>.tgz
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'cd ~/blackbox && docker compose -f docker-compose.yml -f docker-compose.prod.yml stop backend'
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'docker exec -i blackbox_db pg_restore -U blackbox -d blackbox_db --clean --if-exists' < ~/blackbox-backups/db-<시각>.dump
ssh -i ~/.ssh/blackbox.pem ec2-user@team-blackbox.duckdns.org 'cd ~/blackbox && docker compose -f docker-compose.yml -f docker-compose.prod.yml start backend'
```

## 9. 시연 당일 절차

1. **콘솔**: 시작 5분 전에 인스턴스를 시작한다. Docker와 컨테이너는 자동으로 다시 시작된다(1-2분)
2. **휴대폰**: 모바일 데이터로 주소에 접속하여 로그인 화면이 표시되는지 확인한다
3. AI 기능은 준비한 테스트용 프로젝트와 회의록으로만 시연한다(10장)
4. 시연이 끝나면 8장에 따라 백업하고, **콘솔**에서 인스턴스를 **중지**한다. 인스턴스를 종료(삭제)하면 DB와 파일이 삭제된다

접속되지 않으면 서버에서 `docker ps`와 `docker logs blackbox_backend --tail 50`을 확인한다. 부팅 직후 몇 초 동안은 nginx 로그에 backend 연결 거부가 기록되는 것이 정상이다.

## 10. AI 기능(Amazon Bedrock)

Amazon Bedrock 모델을 OpenAI 호환 API의 주소(BASE_URL)와 키로 호출한다. 주소와 키는 관리자가 발급한다. 키는 서버의 `.env`에만 입력하고 저장소, PR, 메신저에 노출하지 않는다.

`.env`에 아래 값을 입력하고 backend를 다시 실행한다. 회의록 요약·액션 아이템 추출과 AI 도우미가 같은 키, 주소, 모델을 사용한다.

```bash
OPENAI_API_KEY=<발급받은 키>
LLM_BASE_URL=<발급받은 BASE_URL. 끝에 /v1을 붙이지 않는다>
LLM_MODEL=bedrock-haiku
SPRING_AI_MODEL_CHAT=openai     # main의 AI 도우미를 활성화한다. none이면 도우미만 비활성화된다
```

- `CLAUDE_API_KEY`는 비워 둔다. 값이 있으면 회의록 요약에 Claude API를 먼저 사용한다
- `SPRING_AI_MODEL_CHAT=openai`인데 `OPENAI_API_KEY`가 비어 있으면 서버가 기동하지 않는다
- 모델은 별칭으로만 호출한다: `bedrock-haiku`(Claude Haiku 4.5), `bedrock-sonnet`(Claude 3.5 Sonnet v2), `bedrock-gpt-5.6-luna`. 사용할 수 있는 별칭은 `curl -s "$LLM_BASE_URL/v1/models" -H "Authorization: Bearer $OPENAI_API_KEY"`로 확인한다
- 키마다 사용 한도가 있어 초과하면 호출이 거부되고("Budget has been exceeded"), 짧은 시간에 요청이 집중되면 429 오류가 발생한다
- Bedrock 호출은 요청 내용이 호출 로그에 남으며, 프롬프트에 개인정보를 포함하지 않는 것이 사용 조건이다
- 호출이 실패하면 AI 기능에서만 오류가 발생하고 나머지는 정상 동작한다

AI 도우미의 질문 세트(`AgentQuestionSetLiveTest`, 21항목)를 이 API로 한 번씩 실행한 결과(2026-10):

| 모델 | 통과 | 실패한 항목 | 호출당 소요 시간 |
| --- | --- | --- | --- |
| `bedrock-haiku` | 18 | 업무로 나누기에서 카드 한 장이 아니라 요구사항마다 한 장씩 생성하였다(내용은 정확함) | 3-13초 |
| `bedrock-sonnet` | 19 | 필수 요구사항 수를 묻는 질문, 상태 요약에서 경보 전달 | 4-32초 |

모델의 응답은 실행할 때마다 달라진다. 모델을 변경하면 같은 테스트를 다시 실행한다.

## 11. 확인한 항목

PC에서 같은 compose 파일로 실행하여 확인한 항목:

- HTTPS 접속, HTTP 요청은 HTTPS로 리디렉션됨
- 설정한 주소에서 온 요청만 허용(다른 출처 403), 로그인 쿠키에 `Secure`
- 파일 업로드와 권한을 확인하는 다운로드. 업로드 폴더가 로그인 없이 접근되지 않음
- 서버에 없는 태그로 실행하면 빌드하지 않고 오류로 중단됨
- DB 포트가 127.0.0.1에만 바인딩되고 해당 주소로 접속됨
- Amazon Bedrock(OpenAI 호환 API)으로 회의록 요약, 액션 아이템 추출, AI 도우미의 도구 호출(10장의 질문 세트)
- 8장의 백업·복원 명령(`pg_dump -Fc`, `pg_restore --clean --if-exists`, 서버 이미지의 `tar`)
- `scripts/ec2-check.sh`

AWS에서 확인한 항목(2026-10-13 – 10-18):

- 4-6장의 절차에 따른 인스턴스, 보안 그룹, 키, 준비 스크립트, DuckDNS, Let's Encrypt 인증서, `.env`
- 시연 이미지를 임시 스택으로 실행하여 `scripts/ec2-check.sh`의 항목 전부, 저장된 파일을 공개 경로로 요청하면 404, AI 질문의 이벤트가 nginx를 거쳐 순서대로 도착
- 별도 이름의 새 DB에 마이그레이션 V29까지 적용, 서버 로그 ERROR 0
- 유휴 메모리: backend 328MB, db 53MB, frontend 29MB, nginx 4MB. 여유 약 1GB
- 중지한 후 다시 시작하면 1-2분 안에 컨테이너가 자동으로 시작됨
- 볼륨 증설(8GB → 20GB) 후 시작하면 파티션과 파일 시스템이 자동으로 확장됨
- SSH는 키로만 접속됨(비밀번호 접속 비활성화)

## 12. 구현하지 않은 항목

- 인증서 자동 갱신. 계속 운영하려면 nginx가 인증 경로(`/.well-known/acme-challenge/`)를 HTTPS로 리디렉션하지 않도록 예외를 설정해야 한다
- S3 백업의 운영 서버 적용과 첫 백업의 복원 확인(8장)
- 서버 모니터링과 장애 알림

## 13. 리소스 정리

시연이 모두 끝나면 8장에 따라 마지막 백업을 수행하고 인스턴스를 종료한다. Elastic IP는 관리자에게 반납을 요청한다. 보안 그룹과 키 페어, DuckDNS 이름도 삭제한다.
