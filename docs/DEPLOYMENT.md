# AWS EC2 배포

Pick Eat 백엔드는 EC2에서 실행 JAR를 systemd로 관리하고, GitHub Actions가 CI 성공 후 새 릴리스를 배포한다.

## 현재 운영 상태 (2026-10-04)

- 운영 주소: `https://api.pickeat.kr` (Elastic IP `3.39.48.167`)
- EC2 생성, bootstrap, GitHub Secrets 등록, 최초 배포, DNS·HTTPS 연결까지 완료했다. 아래 1~3번은 새 인스턴스를 만들 때 따르는 절차다.
- `main`의 CI가 성공하면 자동 CD가 배포한다.
- 인증서 만료일은 2027-01-02이며 certbot 타이머가 자동 갱신한다.
- 후기 이미지 S3: 버킷 `pickeat-review-images-prod`, EC2 역할 `pickeat-backend-ec2`, CloudFront 제공. 업로드 URL 발급 → PUT → CloudFront 조회, `www.pickeat.kr` CORS를 운영에서 확인했다(2026-11-10).

## 확정 구조

- 실행 환경: AWS EC2 프리티어 **t3.micro** (2 vCPU, 1GB RAM) 한 대 + Ubuntu
- 애플리케이션: Java 21 실행 JAR를 systemd로 관리 (`JAVA_OPTS`로 힙 `-Xmx384m` 제한)
- DB: 같은 인스턴스의 Docker 컨테이너 `pickeat-postgres` (`postgis/postgis:16-3.4`, CI와 같은 이미지). `127.0.0.1:5432`에만 바인딩하고 데이터는 `pickeat-pgdata` 볼륨에 저장
- 프록시: Nginx가 80/443을 받아 `127.0.0.1:8080`으로 전달하고, `/actuator/**`는 외부에 404로 막음. HTTPS 인증서는 Let's Encrypt(certbot)
- 메모리 보완: 2GB swap (`vm.swappiness=10`)
- 백업: 매일 03:30 `pg_dump`로 `/var/backups/pickeat`에 7일치 보관
- 애플리케이션 경로: `/opt/pickeat`
- 환경변수 파일: `/etc/pickeat/pickeat.env` (DB 비밀번호·JWT 비밀값은 bootstrap이 최초 1회 무작위 생성)
- 배포 트리거: `main` 브랜치의 `Backend CI` 성공 또는 수동 실행
- 안전장치: GitHub 저장소 변수 `DEPLOY_ENABLED=true`일 때만 배포
- 검증: `GET /actuator/health`가 `UP`인지 확인
- 실패 처리: 헬스체크 실패 시 직전 심볼릭 링크로 롤백

사용자가 늘어 메모리가 부족해지면 DB만 RDS로 옮긴다. 애플리케이션은 `DB_URL` 등 환경변수만 바꾸면 된다.

## 1. EC2 준비

Ubuntu 24.04 t3.micro를 만들고 Elastic IP를 연결한다. 루트 EBS는 프리티어 한도(30GB) 안에서 20GB 이상을 권장한다. 보안 그룹은 다음만 허용한다.

- SSH 22: GitHub-hosted runner의 IP가 고정되지 않아 현재 `0.0.0.0/0`으로 열어 두었다. 키 인증 전용(`PasswordAuthentication no`)과 fail2ban으로 보완한다. 관리자 IP `/32`로만 열면 CD의 `scp`가 약 2분 뒤 exit 255로 실패한다. OIDC + SSM 배포로 바꾸면 22번을 닫을 수 있다
- HTTP 80 / HTTPS 443: 사용자 트래픽
- 8080, 5432: 열지 않음 (둘 다 인스턴스 내부에서만 사용)

저장소의 `deploy/ec2` 디렉터리를 EC2로 복사하고 최초 한 번 실행한다. 두 번째 인자는 API 도메인이다.

```bash
sudo ./deploy/ec2/bootstrap.sh ubuntu api.pickeat.kr
sudoedit /etc/pickeat/pickeat.env   # GOOGLE_PLACES_API_KEY, MAIL_PASSWORD 입력
```

회원가입 인증 메일은 기본 발신 계정 `cki08543@gmail.com`의 SMTP 앱 비밀번호를 `MAIL_PASSWORD`에 넣는다. Gmail 계정의 2단계 인증을 켠 뒤 발급한 앱 비밀번호를 쓴다.

관리자 대시보드(`https://api.pickeat.kr/admin.html`)는 HTTP Basic으로 보호한다. 계정 이름은 `ADMIN_USERNAME`(기본 `admin`)이고 비밀번호 `ADMIN_PASSWORD`는 기본값이 없어 **없거나 빈 값이면 앱이 기동하지 않는다.** 새 인스턴스는 bootstrap이 무작위 값을 만들고, 기존 인스턴스는 `/etc/pickeat/pickeat.env`에 직접 넣은 뒤 재시작한다. 이 설정이 없는 서버에 배포하면 헬스체크 실패로 자동 롤백되므로 **환경변수를 먼저 넣고 배포한다.** 로컬(`local` 프로필)은 `admin123`이다. 집계 내용은 [domains/admin.md](domains/admin.md) 참고.

Swagger UI(`https://api.pickeat.kr/swagger-ui/index.html`)는 기본으로 꺼져 있다. 켜려면 `/etc/pickeat/pickeat.env`에 `SWAGGER_ENABLED=true`와 `DOCS_PASSWORD`를 넣고 재시작한다. 계정 이름은 `DOCS_USERNAME`(기본 `admin`)이고, 관리자 대시보드와 별개인 HTTP Basic 계정이다. `SWAGGER_ENABLED=true`인데 `DOCS_PASSWORD`가 비어 있으면 앱이 기동하지 않으니 **값을 먼저 넣고 재시작한다.** 프론트에는 이 문서 계정만 공유한다(2026-11-09).

기존 Google 식당의 전화번호·영업시간 백필은 기본으로 꺼져 있다. 켜려면 `/etc/pickeat/pickeat.env`에 `CONTACT_BACKFILL_ENABLED=true`를 넣고 재시작한다. 매월 1일 18시(KST)에 최대 1,000곳(`CONTACT_BACKFILL_MONTHLY_LIMIT`)을 Place Details로 조회하며, 결과는 `연락처 백필 완료` 로그로 남는다. 로그의 대상 수가 0이 되면 다시 끈다. 같은 달에 Place Details Enterprise 사용량이 따로 있으면 무료 한도(월 1,000건)를 넘을 수 있으니 콘솔에서 먼저 확인한다.

폐업 의심 점검은 공공데이터포털 일반인증키(Decoding)를 `DATA_GO_KR_SERVICE_KEY`에 넣어야 동작한다. 비어 있어도 앱은 기동하고 점검만 건너뛴다. 확인 절차는 [OPERATIONS.md](OPERATIONS.md) "폐업 의심 식당 확인" 참고(2026-12-22).

추천용 Nearby Search 필드 마스크에 `places.parkingOptions`를 더했다(2026-11-03). 이미 `goodForChildren`·`allowsDogs` 같은 Atmosphere 필드를 요청하고 있어 같은 과금 등급(Nearby Search Enterprise + Atmosphere)으로 판단하지만, 배포 후 Google Cloud 콘솔에서 SKU별 사용량이 바뀌지 않았는지 확인한다.

관리자 운영 상태의 느린 쿼리 TOP 10은 PostgreSQL `pg_stat_statements`를 쓴다. 새 인스턴스는 bootstrap이 컨테이너를 `-c shared_preload_libraries=pg_stat_statements`로 띄운다. bootstrap 이전에 만든 기존 컨테이너는 아래처럼 켠다(DB가 몇 초 멈춘다). 설정은 데이터 볼륨의 `postgresql.auto.conf`에 남는다.

```bash
sudo docker exec -it pickeat-postgres psql -U pick_eat -d pick_eat -c "ALTER SYSTEM SET shared_preload_libraries = 'pg_stat_statements'"
sudo docker restart pickeat-postgres
```

bootstrap은 swap, Java·Docker·Nginx·certbot 설치, PostGIS 컨테이너 실행, Nginx 설정, 백업 cron, systemd 서비스 등록을 한 번에 처리한다. 여러 번 실행해도 기존 환경변수 파일과 DB 볼륨은 유지된다. 단, Nginx 설정 파일은 템플릿으로 덮어쓰므로 **HTTPS 발급 뒤에 다시 실행하면 certbot이 넣은 SSL 설정이 사라진다.** 그때는 `sudo certbot --nginx -d api.pickeat.kr`를 다시 실행한다. 환경변수 파일은 Git에 커밋하지 않는다.

### 도메인과 HTTPS

1. DNS에 A 레코드 `api.pickeat.kr → Elastic IP`를 추가한다.
2. 전파를 확인한 뒤 인증서를 발급한다. 갱신은 certbot 타이머가 자동으로 처리한다.

```bash
sudo certbot --nginx -d api.pickeat.kr --redirect
sudo certbot renew --dry-run
```

Nginx 설정 파일은 `/etc/nginx/sites-available/pickeat`이다. IP로 bootstrap했다면 발급 전에 `server_name`을 도메인으로 바꾼다.

확인할 때 `curl -I`(HEAD)는 쓰지 않는다. 인증 없이 허용된 메서드가 GET뿐이라 401이 나온다.

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://api.pickeat.kr/api/v1/discovery-spots   # 200
curl -s -o /dev/null -D - -H "Origin: https://www.pickeat.kr" https://api.pickeat.kr/api/v1/discovery-spots | grep -i access-control
```

### IP별 요청 제한

Nginx는 접속 IP마다 아래 세 그룹의 처리율을 따로 계산한다. 같은 그룹에 속한 경로는 한도를 공유한다. `nodelay`는 `burst`만큼의 일시 초과 요청을 대기 없이 통과시킨다. 브라우저의 CORS 사전 요청이 실제 API 호출 한도를 소진하지 않도록 `OPTIONS`는 세 그룹 모두에서 집계하지 않는다.

| 그룹 | API 경로 | IP당 처리율 | `burst` |
| --- | --- | ---: | ---: |
| 인증 메일 (`mail`) | `POST /api/v1/auth/email-verifications`<br>`POST /api/v1/auth/password-reset/email-verifications` | 분당 10건 | 10 |
| 인증 (`auth`) | `POST /api/v1/auth/login`<br>`POST /api/v1/auth/signup`<br>`POST /api/v1/auth/password-reset`<br>`POST /api/v1/auth/email-verifications/confirm` | 분당 30건 | 20 |
| 식당 사진 (`photo`) | `GET /api/v1/restaurants/{id}/photo`<br>`GET /api/v1/restaurants/{id}/photo/attributions` (숫자 ID) | 분당 300건 | 100 |

메일 한도에는 전시장처럼 한 IP를 공유하는 사용자가 동시에 가입할 수 있도록 여유를 뒀다. 앱에서도 이메일당 1분 재발송 간격과 인증번호 검증 실패 5회 제한을 적용한다.

한도를 넘기면 Nginx가 기본 HTML 본문으로 `429 Too Many Requests`를 반환하고 오류 로그에 `warn`으로 남긴다. 프론트는 본문을 파싱하기 전에 HTTP 상태 코드 `429`를 처리한다. 다른 출처에서 브라우저로 직접 호출하면 Nginx의 `429` 응답에 CORS 헤더가 없어 상태 코드가 네트워크 오류로 가려질 수 있다.

#### 기존 운영 설정에 반영

1. `/etc/nginx/sites-enabled/pickeat`가 가리키는 설정 파일(기본 `/etc/nginx/sites-available/pickeat`)을 백업한다. certbot이 추가한 인증서·HTTPS·HTTP 리다이렉트 설정을 보존하려면 저장소의 [Nginx 템플릿](../deploy/ec2/nginx-pickeat.conf)으로 덮어쓰지 않고 기존 파일에 아래 설정을 추가한다.
2. `map` 블록과 `limit_req_zone` 세 줄을 파일 상단의 `server` 블록 밖에 순서대로 한 번만 추가한다. 이 사이트 파일은 Nginx의 `http` 블록에서 읽힌다.
3. 요청을 앱으로 전달하는 HTTPS `server` 블록에 `limit_req_status`, `limit_req_log_level`, 경로별 `location` 블록을 추가한다. `location /` 안의 `proxy_set_header` 네 줄을 해당 `server` 블록으로 옮겨 프록시 경로에서 상속받게 한다. `/actuator/`의 404 응답과 본문 크기 제한은 기존 설정을 사용한다.
4. `sudo nginx -t`로 설정을 검사하고 성공하면 `sudo systemctl reload nginx`로 반영한다.

#### 남은 위험

- 전시장 동시 가입을 위해 메일 한도를 높였으므로 한 IP에서 장시간 발송하거나 여러 IP에서 발송하면 Gmail 일일 발송 한도에 도달할 수 있다.

### 백업

로컬 `pg_dump`는 실수로 데이터를 지운 경우를 대비한 것이다. 인스턴스 자체를 잃는 경우를 대비해 AWS Data Lifecycle Manager로 루트 EBS의 일일 스냅샷도 설정한다.

```bash
sudo /usr/local/bin/pickeat-backup          # 수동 백업
docker exec -i pickeat-postgres pg_restore -U pick_eat -d pick_eat --clean < /var/backups/pickeat/pick_eat-YYYY-MM-DD.dump
```

### 후기·프로필 이미지 S3

후기 이미지(`reviews/{memberId}/`)와 프로필 이미지(`profiles/{memberId}/`)는 같은 버킷을 쓰며, 클라이언트가 presigned URL로 S3에 직접 올린다. 설정하지 않아도 애플리케이션은 정상 동작하고, 업로드 URL 발급만 `REVIEW_006`(503)으로 거부된다.

1. S3 버킷을 만든다(서울 리전). 이미지를 그대로 제공하려면 `reviews/*`·`profiles/*`에 공개 읽기를 허용하거나 CloudFront를 앞에 둔다.
2. 버킷 CORS에 프론트 origin의 `PUT`을 허용한다.

```json
[{"AllowedOrigins": ["https://www.pickeat.kr", "https://pickeat.kr", "http://localhost:5173"], "AllowedMethods": ["PUT"], "AllowedHeaders": ["Content-Type"], "MaxAgeSeconds": 3600}]
```

3. EC2 인스턴스 역할에 `s3:PutObject`를 `arn:aws:s3:::<버킷>/reviews/*`와 `arn:aws:s3:::<버킷>/profiles/*`에만 허용한다. 액세스 키는 쓰지 않는다. (2026-10-08 프로필 이미지 추가 — 기존 정책이 `reviews/*`만 허용하면 `profiles/*`를 Resource에 추가해야 프로필 업로드 PUT이 403이 나지 않는다.)
   탈퇴 회원의 사진을 지우려면 같은 두 경로에 `s3:DeleteObject`를, 버킷 `arn:aws:s3:::<버킷>`에 `s3:ListBucket`(조건 `s3:prefix`가 `reviews/*`·`profiles/*`)을 추가한다(2026-12-22). 없으면 탈퇴는 되지만 사진이 남고 오류 로그가 쌓인다.
4. `/etc/pickeat/pickeat.env`에 값을 넣고 서비스를 재시작한다.

```bash
REVIEW_IMAGE_BUCKET=<버킷 이름>
REVIEW_IMAGE_REGION=ap-northeast-2
REVIEW_IMAGE_BASE_URL=            # CloudFront를 쓰면 https://xxxx.cloudfront.net
sudo systemctl restart pickeat-backend.service
```

presigned PUT은 파일 크기를 제한하지 못한다. 필요해지면 S3 버킷 정책이나 presigned POST로 바꾼다.

## 2. GitHub Environment와 Secret

GitHub 저장소에 `production` Environment를 만든다. 필요한 경우 승인자를 설정한다.

Secrets:

- `EC2_HOST`: EC2 공개 DNS 또는 고정 도메인
- `EC2_USER`: 예: `ubuntu`
- `EC2_SSH_PRIVATE_KEY`: 배포 전용 SSH 개인 키
- `EC2_KNOWN_HOSTS`: EC2 SSH 호스트 키 한 줄

Repository variable:

- `DEPLOY_ENABLED`: 준비가 끝난 뒤에만 `true`

호스트 키는 신뢰 가능한 경로로 확인한 뒤 등록한다. 편의를 위해 SSH 검증을 끄지 않는다.

## 3. 첫 배포

1. `/etc/pickeat/pickeat.env` 설정을 확인한다.
2. GitHub의 `Backend CD` 워크플로를 수동 실행한다.
3. EC2에서 상태를 확인한다.

```bash
sudo systemctl status pickeat-backend.service
journalctl -u pickeat-backend.service -n 200 --no-pager
curl --fail http://127.0.0.1:8080/actuator/health
```

이후 `main` CI가 성공하면 CD가 자동 실행된다.

## 4. 상태 확인

```bash
docker ps --filter name=pickeat-postgres
free -h                                    # swap 사용량 확인
curl --fail https://api.pickeat.kr/api/v1/discovery-spots
```

## 롤백

자동 헬스체크 실패 시 배포 스크립트가 직전 릴리스로 되돌린다. 2026-11-10 운영에서 깨진 jar로 `deploy.sh`를 돌려 검증했다. 헬스체크 60초 실패 후 직전 릴리스로 되돌아갔고, 다시 정상 응답하기까지 약 87초 걸렸다(그동안 API 응답 없음). 수동 롤백은 `/opt/pickeat/releases`의 정상 릴리스를 `/opt/pickeat/current`가 가리키도록 바꾼 뒤 서비스를 재시작한다.
