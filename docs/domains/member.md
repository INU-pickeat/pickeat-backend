# 회원·인증

코드: `src/main/java/com/pickeat/pickeatbackend/domain/member/`. 이 도메인의 현재 규칙과 결정 기록이다. 진행 현황은 [progress.md](../progress.md), API 명세 원본은 Notion BE > API SPECIFICATION이다.

## 현재 프로필 이미지 업로드 규칙

- `POST /api/v1/me/profile-image/upload-url`는 `{"contentType":"image/jpeg","contentLength":482113}`을 받는다. `contentLength`는 전환 기간에 선택이며, 보내는 경우 압축을 마친 파일 기준 1~5,242,880바이트(5MB)여야 한다. 범위를 벗어나면 400 `GLOBAL_001`을 반환한다.
- 응답은 기존과 같은 `{uploadUrl,imageUrl,contentType,expiresAt}`이다. 크기가 있으면 후기와 같은 방식으로 `Content-Length`를 PUT URL에 서명한다. 생략하면 기존과 같이 크기 서명 없이 발급한다. [후기 이미지 업로드 규칙](review.md#현재-이미지-업로드-규칙)

## 현재 이메일 인증 규칙

- 가입은 `POST /api/v1/auth/email-verifications`, 비밀번호 재설정은 `POST /api/v1/auth/password-reset/email-verifications`로 인증번호를 발송한다. 두 API는 204를 반환한다.
- 공통 확인 API `POST /api/v1/auth/email-verifications/confirm`은 `email`과 `code`를 받아 200과 `verificationToken`·`expiresAt`을 반환한다. `expiresAt`은 ISO 8601 UTC 시각이다. 인증번호 한 개로 토큰을 한 번만 발급하며, 같은 번호로 다시 확인하면 `MEMBER_006`(400)이다. 응답을 잃었으면 인증번호를 새로 발송해 확인한다. 새 번호를 발송하면 이전 토큰도 무효가 된다.
- 가입 요청(`POST /api/v1/auth/signup`)은 `email`·`password`·`nickname`과 가입용 `verificationToken`을 받는다. 재설정 요청(`POST /api/v1/auth/password-reset`)은 `email`·`newPassword`와 재설정용 `verificationToken`을 받는다. 토큰은 확인 후 기본 30분(`EMAIL_VERIFICATION_SIGNUP_VALIDITY_MS`) 동안 같은 이메일과 용도로 한 번 쓸 수 있다. 토큰이 없거나 일치하지 않거나, 만료·사용 완료되었거나, 용도가 다르면 `MEMBER_005`(403)다.
- 메일 발송에 실패하면(`MEMBER_009`) 아직 확인하지 않은 그 인증번호를 지운다. 재발송 제한 없이 바로 다시 요청할 수 있고, 이전에 받은 번호와 토큰은 무효가 된다.
- 인증번호 유효기간 10분, 재발송 제한 1분, 실패 한도 5회를 유지한다. 이메일은 `strip()` + 소문자로 정규화한다. 비밀번호 재설정이 완료되면 해당 회원의 모든 refresh token을 폐기한다.

## 현재 회원 탈퇴 규칙

- `DELETE /api/v1/me`에 `{"password":"..."}`를 보낸다. 성공하면 204다. 비밀번호가 틀리면 `MEMBER_010`(403), 이미 탈퇴했으면 `MEMBER_003`(404)이다.
- 회원, 후기(공개 포함)·사진·키워드·좋아요, Pick, 추천 세션(위치 포함), 식당·후기 신고, 차단 기록, 로그인 토큰, 이메일 인증 기록을 모두 지운다. 되돌릴 수 없다. 같은 이메일로 다시 가입할 수 있다.
- 이미 발급된 access token은 만료(30분)까지 형식상 유효하지만 회원이 없어 Pick·후기는 남길 수 없다. 프론트는 성공 응답을 받으면 저장한 토큰을 지운다.

## 현재 작성자 차단 규칙

차단 API와 적용 화면은 [review.md](review.md#현재-신고차단숨김-규칙)에 있다. 한 방향이며 차단한 쪽에서만 상대의 후기와 좋아요 알림이 사라진다.

## 결정 기록 (최신순)

구현 당시의 판단과 결과다. 현재 규칙과 다르면 현재 규칙이 우선이다.

### 회원 탈퇴 추가 (2026-12-22)

- Google Play는 계정을 만들 수 있는 앱에 앱 안 탈퇴와 웹 탈퇴 경로를 모두 요구한다. 앱이 가입을 외부 브라우저로 보내도 적용된다. [계정 삭제 요건](https://support.google.com/googleplay/android-developer/answer/13327111)
- 익명화 대신 완전 삭제를 골랐다. 닉네임을 지워도 후기 본문과 사진에 개인을 알아볼 정보가 남을 수 있고, 남긴다면 방침과 탈퇴 화면에 따로 알려야 한다. 대신 탈퇴하면 그 회원의 공개 후기가 피드와 식당 한줄평에서 사라진다.
- 로그인 상태에서도 비밀번호를 다시 확인한다. 틀렸을 때 401을 주면 앱이 로그인 만료로 처리하므로 403을 쓴다.
- DB 삭제를 먼저 확정하고 S3 사진을 지운다. 사진 삭제가 실패해도 탈퇴는 완료되고 회원 번호를 로그에 남긴다. 후속 처리는 [OPERATIONS.md](../OPERATIONS.md) "탈퇴 회원 사진 삭제 실패" 참고.
- 한계: 탈퇴 뒤에도 남은 access token(최대 30분)으로 사진 업로드 URL을 받아 올리면 그 파일은 남는다. 프론트가 토큰을 지우므로 일부러 하지 않으면 생기지 않는다. 비밀번호 대입 횟수 제한은 로그인 API에만 있고 탈퇴 API에는 없다. CloudFront에 캐시된 사진은 캐시가 만료될 때까지 보일 수 있다.

### 인증 메일 발송을 트랜잭션 밖으로 분리 (2026-12-22)

- 메일 발송까지 한 트랜잭션이라 메일 서버를 기다리는 동안 DB 커넥션과 인증 행 잠금을 잡고 있었다. 타임아웃도 없어 메일 서버가 멈추면 끝없이 기다렸다. 인증번호를 먼저 커밋한 뒤 발송하고, SMTP 연결·읽기·쓰기 타임아웃을 5초로 두었다.
- 발송 실패 시 이전 상태를 복구하지 않고 이번에 발급한 미확인 번호만 지운다. 전에는 롤백으로 이전 번호·토큰이 살아남았지만, 새 번호를 요청하면 이전 것은 무효라는 기존 규칙과 맞췄다. 메일은 도착했는데 응답만 잃은 사이에 확인을 마쳤다면 지우지 않는다.
- 처음 요청하는 이메일은 잠글 행이 없어 동시 요청이 모두 통과할 수 있었다. 빈 행을 `ON CONFLICT DO NOTHING`으로 먼저 넣고 잠가, 항상 한 통만 보내고 나머지는 `MEMBER_008`로 거부한다.

### 프로필 이미지 업로드 크기 제한 (2026-12-15)

- 후기와 같은 S3 버킷에 저장하므로 대용량 업로드에 따른 비용을 줄이기 위해 프로필에도 장당 5MB와 기존 공통 입력 오류 `GLOBAL_001`을 적용했다.
- 프론트·앱 배포 후 `contentLength`를 필수로 전환한다. 전환 전까지 크기를 생략한 URL에는 크기 제한이 없다. [전환 작업](../progress.md#구현-현황)

### 가입·비밀번호 재설정에 일회용 이메일 인증 토큰 적용 (2026-12-15)

- 2026-12-15 보안 점검에서 가입·재설정 요청을 승인할 때 이메일의 인증 완료 여부만 확인하는 권한 검증 누락을 확인했다. 인증번호를 확인한 요청에만 토큰을 발급하고, 후속 요청이 그 토큰을 제시하도록 바꿨다.
- V40에 인증번호 발송 용도와 토큰 해시를 추가했다. 토큰은 `SecureRandom`으로 생성한 32바이트를 패딩 없는 Base64URL로 인코딩하며, DB에는 refresh token과 같은 방식의 SHA-256 해시를 저장한다. 인증번호마다 한 번만 발급해 확인 응답 순서와 관계없이 발급한 토큰 하나를 사용할 수 있게 했다.
- 같은 행을 읽은 확인 요청이 실패 횟수를 덮어쓸 수 있어 이메일 인증 행에 쓰기 잠금을 걸었다. 토큰 소비는 이메일·해시·용도·만료 시각을 조건으로 한 `DELETE`의 삭제 행 수가 1일 때만 성공한다. 토큰 소비와 가입 또는 비밀번호 변경은 같은 트랜잭션에서 처리한다.
- 배포 전에 발급·확인된 인증 행에는 용도와 토큰 해시가 비어 있어 사용할 수 없다. 진행 중이던 사용자는 인증번호를 재발송해 처음부터 인증해야 한다. 확인 응답과 후속 요청 형식이 함께 바뀌므로 프론트와 동시에 배포한다.

### 비밀번호 찾기 구현 결과 (2026-10-12)

- 흐름은 `POST /api/v1/auth/password-reset/email-verifications`(발송) → 기존 `POST /api/v1/auth/email-verifications/confirm`(확인) → `POST /api/v1/auth/password-reset`(`{email, newPassword}`)이다. 모두 인증 없이 호출하며 성공 시 204를 반환한다.
- 가입용 인증과 같은 `email_verifications` 테이블과 규칙(유효 10분, 재발송 1분, 실패 5회, 확인 후 30분)을 쓴다. 가입용은 미가입 이메일, 재설정용은 가입한 이메일에만 발송하므로 한 테이블에서 섞이지 않아 마이그레이션이 없다.
- 비밀번호를 바꾸면 그 회원의 refresh token을 모두 삭제해 모든 기기에서 다시 로그인하게 한다. 이미 발급된 access token은 만료(30분)까지 유효하다.
- 오류 코드: 가입하지 않은 이메일 `MEMBER_003`(404), 확인하지 않고 재설정 `MEMBER_005`(403), 새 비밀번호 8~64자 위반 `GLOBAL_001`(400). 인증번호 관련 오류는 가입 인증과 같다. 가입 API가 이미 `MEMBER_001`로 가입 여부를 알려 주므로 이메일 존재 여부를 숨기지 않았다.

### 프로필 이미지 업로드 (2026-10-08)

- `POST /api/v1/me/profile-image/upload-url` `{ "contentType": "image/jpeg" }` → `{ uploadUrl, imageUrl, contentType, expiresAt }`. 클라이언트가 `uploadUrl`에 같은 `Content-Type`으로 PUT한 뒤 `imageUrl`을 `PATCH /api/v1/me`의 `profileImageUrl`로 보낸다.
- 후기 이미지와 같은 버킷·같은 서명 방식(10분 유효, JPEG·PNG·WebP)을 쓰고 경로만 `profiles/{memberId}/`로 나눈다. 별도 저장소를 두지 않은 이유는 버킷·CloudFront·CORS 설정을 한 번으로 끝내기 위해서다. 오류 코드도 후기 이미지와 같다(400 `REVIEW_005`, 503 `REVIEW_006`).
- 프로필 경로의 이미지는 후기에 붙일 수 없다(후기 첨부는 `reviews/{memberId}/`만 허용).
- `PATCH /api/v1/me`의 `profileImageUrl`은 기존처럼 http(s) URL이면 받는다. 업로드 URL로 올린 이미지만 받도록 좁히는 것은 프론트 연동이 끝난 뒤 결정한다.

### 이메일 인증 구현 결과 (2026-10-07)

- 흐름은 `POST /api/v1/auth/email-verifications`(발송) → `POST /api/v1/auth/email-verifications/confirm`(확인) → 기존 `POST /api/v1/auth/signup`이다. 회원가입 요청 본문은 바꾸지 않았다. 두 인증 API는 인증 없이 호출하며 성공 시 204를 반환한다.
- 인증번호는 `SecureRandom` 6자리 숫자이고 DB(`email_verifications`, V20)에는 BCrypt 해시만 저장한다. 유효 10분, 재발송 1분 제한, 실패 5회 초과 시 거부, 인증 후 30분 안에 가입해야 한다. 가입에 성공하면 인증 정보를 삭제해 재사용을 막는다.
- 이메일은 발송·확인·가입·로그인 모두 `strip()` + 소문자로 정규화한다.
- 오류 코드: `MEMBER_005`(403, 미인증), `MEMBER_006`(400, 잘못된 번호), `MEMBER_007`(410, 만료), `MEMBER_008`(429, 재발송 제한), `MEMBER_009`(503, 메일 발송 실패). 이미 가입된 이메일은 기존 `MEMBER_001`(409).
- 발신 계정은 Gmail SMTP(`cki08543@gmail.com`)다. 운영 서버 `/etc/pickeat/pickeat.env`의 `MAIL_PASSWORD`에 앱 비밀번호(영문 소문자 16자, 공백 없이)를 넣었고, 2026-10-07 운영에서 발송·수신·확인을 검증했다.
- 당시 확인 API는 인증 완료 여부를 먼저 확인해 이미 인증된 이메일의 재확인 요청에 204를 반환했다.

### Member 프로필 구현 결과 (2026-09-28)

- `members.bio VARCHAR(150)` 컬럼을 추가했다(V16). 기획서에 길이 제한이 없어 150자로 정한 구현 판단이며, 기획 확정 시 조정한다.
- `GET /api/v1/me`는 `memberId`·`email`·`nickname`·`bio`·`profileImageUrl`을 반환한다. 비밀번호는 응답에 포함하지 않는다.
- `PATCH /api/v1/me`는 부분 수정이다. 생략(`null`)한 필드는 그대로 두고, `bio`·`profileImageUrl`은 빈 문자열이면 삭제한다. `nickname`은 앞뒤 공백을 제거한 뒤 검증하며, 한글 완성형·영문·숫자만 최대 10자까지 허용한다(공백·특수문자·이모지·자모 불가, 회원가입도 동일). DB 컬럼도 `VARCHAR(10)`으로 줄였다(V17).
- 프로필 이미지는 Object Storage(S3 여부 미확정)가 아직 없어 업로드 API 없이 `http(s)` URL 문자열만 받는다. 저장소가 확정되면 리뷰 이미지와 같은 업로드 흐름을 붙인다.
- 토큰의 회원이 없으면 `MEMBER_003`(404)으로 응답한다.

### Refresh Token 구현 결과 (2026-09-28)

- 로그인 응답에 `refreshToken`을 추가했다. 형식은 32바이트 무작위 값의 Base64URL 문자열이며 JWT가 아니다. 유효기간은 14일(`JWT_REFRESH_TOKEN_VALIDITY_MS`, 기본 1209600000)이고 access token은 기존대로 30분이다.
- DB(`refresh_tokens`, V18)에는 원문 대신 SHA-256 해시만 저장한다. 로그인한 기기마다 행이 하나씩 생겨 기기별로 따로 로그아웃된다. 회원이 삭제되면 함께 지운다.
- `POST /api/v1/auth/refresh`는 refresh token을 받아 새 access·refresh token 쌍을 돌려준다. 쓴 토큰은 바로 지운다(rotation). 없거나 이미 쓴 토큰, 만료된 토큰은 모두 `MEMBER_004`(401)이다. 같은 토큰으로 동시에 요청하면 삭제 행 수로 판별해 한 요청만 성공한다.
- `POST /api/v1/auth/logout`은 refresh token을 폐기하고 204를 돌려준다. access token이 만료된 뒤에도 로그아웃할 수 있도록 인증 없이 호출하며, 이미 없는 토큰이어도 204다. 이미 발급된 access token은 만료(최대 30분)까지 유효하다.
- 쿠키를 쓰지 않는 기존 방식(Authorization 헤더, CORS credentials 불허)을 유지해 토큰은 요청·응답 body로 주고받는다.
- 만료된 토큰 행은 같은 회원이 새로 발급받을 때 정리한다. 별도 정리 배치는 두지 않는다.
- 재사용 감지(이미 쓴 토큰이 다시 오면 그 계열 토큰 전체 폐기)는 구현하지 않았다. 탈취 대응이 필요해지면 `family_id` 컬럼을 추가한다.
