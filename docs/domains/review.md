# 후기·피드

코드: `src/main/java/com/pickeat/pickeatbackend/domain/review/`. 이 도메인의 현재 규칙과 결정 기록이다. 진행 현황은 [progress.md](../progress.md), API 명세 원본은 Notion BE > API SPECIFICATION이다.

## 현재 이미지 업로드 규칙

- `POST /api/v1/reviews/images/upload-urls`는 `{"images":[{"contentType":"image/jpeg","contentLength":482113}]}`를 받는다. 사진은 1~5장이고 각 `contentLength`는 압축을 마친 파일 기준 1~5,242,880바이트(5MB)다.
- 전환 기간에는 기존 `{"contentTypes":["image/jpeg"]}` 형식도 1~5장까지 받으며 크기를 서명하지 않는다. 두 형식을 함께 보내거나 둘 다 누락하면 400 `GLOBAL_001`이다. 새 형식에서 크기가 빠지거나 범위를 벗어나도 같은 오류를 반환한다.
- 응답은 기존과 같은 `{uploads:[{uploadUrl,imageUrl,contentType,expiresAt}]}`이며 10분간 유효하다. 크기가 있는 URL에는 `Content-Length`를 서명하므로 PUT 요청에는 URL을 발급받은 파일 그대로를 본문으로 보낸다. S3는 서명된 헤더 값이 달라지면 요청을 거부한다. [AWS S3 서명 검증](https://docs.aws.amazon.com/AmazonS3/latest/developerguide/sigv4-query-string-auth.html)

## 현재 신고·차단·숨김 규칙

- **신고.** `POST /api/v1/reviews/{reviewId}/reports`에 `{"reason":"ABUSE","detail":"..."}`를 보낸다. 성공하면 본문 없이 201이다. `reason`은 `ABUSE`(욕설·비방), `SEXUAL`(음란·불쾌), `SPAM`(광고·도배), `FALSE_INFO`(거짓 정보), `PRIVACY`(개인정보), `PROFILE`(작성자 닉네임·프로필 사진), `OTHER`이고 `detail`은 선택(최대 300자)이다. 한 사람이 같은 후기를 한 번만 신고할 수 있다(`REVIEW_010`, 409). 본인 후기는 `REVIEW_011`(400), 볼 수 없는 후기는 `REVIEW_001`(404)이다.
- **차단.** `POST`·`DELETE /api/v1/members/{memberId}/block`은 여러 번 불러도 204다. 해제는 차단한 적이 없어도 204다. 목록은 `GET /api/v1/me/blocks`다. 차단할 때 자기 자신은 `MEMBER_011`(400), 없는 회원은 `MEMBER_003`(404)이다. 작성자 번호는 피드와 후기 상세의 `authorId`로 받는다.
- **관리자 숨김.** 관리자 화면 "신고된 후기"에서 숨기거나 문제 없음으로 처리한다. `reviews.hidden_at`에 저장하며 작성자가 고르는 공개 범위와 따로 관리한다. 작성자가 고치거나 다시 공개해도 풀리지 않는다.

| 화면 | 관리자가 숨긴 후기 | 내가 차단한 작성자의 후기 | 내가 신고한 후기 |
| --- | --- | --- | --- |
| 공개 피드 | 안 보임 | 안 보임 | 안 보임 |
| 한줄평(식당 상세·요약·추천·탐색) | 다음 후기로 바뀜 | 로그인했으면 다음 후기로 바뀜 | 로그인했으면 다음 후기로 바뀜 |
| 후기 수·상위 키워드 | 빠짐 | 그대로 | 그대로 |
| 후기 주소로 직접 조회·좋아요 | 작성자만 조회 가능 | 가능 | 가능 |
| 내 좋아요 알림 | 해당 없음 | 차단한 회원의 좋아요는 안 보임 | 해당 없음 |

- 식당 상세와 후기 요약의 `oneLineReviewId`는 한줄평의 원본 후기 번호다. 운영자 한줄평이거나 후기가 없으면 `null`이다. 두 API는 로그인 없이도 열리므로, 신고·차단을 반영하려면 앱과 웹이 access token을 함께 보내야 한다. 피드가 없는 화면에서도 한줄평을 신고할 수 있게 내려준다.

## 결정 기록 (최신순)

구현 당시의 판단과 결과다. 현재 규칙과 다르면 현재 규칙이 우선이다.

### 신고·차단·관리자 숨김 (2026-12-22)

- 앱이 Google Play에 공개되려면 다른 사용자의 글을 신고하고 작성자를 차단할 수 있어야 한다([정책](https://support.google.com/googleplay/android-developer/answer/9876937)). 앱에 피드가 없어도 식당 상세의 한줄평이 다른 사용자의 글이다.
- 신고가 쌓여도 자동으로 숨기지 않는다. 사용자가 적어 몇 명의 장난 신고로 후기가 사라질 수 있다. 대신 신고한 사람에게는 바로 감춘다.
- 차단은 한 방향이다. 차단당한 사람에게 표시나 알림이 없고, 그 사람에게는 내 후기가 계속 보인다.
- 숨김 여부를 작성자에게 알리지 않는다. 필요해지면 후기 응답에 표시를 추가한다.
- 좋아요를 누른 후기가 비공개로 바뀌면 취소가 404로 실패하던 문제를 함께 고쳤다.
- 한계: 숨긴 후기를 작성자가 지우고 같은 내용을 새로 쓰면 다시 보인다. 새 Pick으로도 쓸 수 있어 후기 단위로는 막을 수 없다. 반복하는 회원이 나오면 작성 정지를 만든다.
- 남은 일: 이용약관 동의 기록. 약관 문서가 정해진 뒤 만든다. 닉네임·프로필 사진을 관리자가 직접 바꾸는 기능은 없다.

### 후기 이미지 업로드 크기 제한 (2026-12-15)

- 대용량 파일의 반복 업로드로 S3 저장·전송 비용이 늘어나는 것을 줄이기 위해 장당 5MB를 적용했다. 웹에서 압축한 JPEG의 일반적인 크기(0.2~0.6MB)를 고려했다.
- 크기 오류는 기존 공통 입력 오류 `GLOBAL_001`을 사용한다. 이미지 형식 오류 `REVIEW_005`와 저장소 미설정 오류 `REVIEW_006`은 각각 기존 조건에 사용한다.
- 프론트·앱 배포 후 `contentLength`를 필수로 전환하고 `contentTypes` 형식을 제거한다. 전환 전까지 기존 형식으로 발급한 URL에는 크기 제한이 없다. [전환 작업](../progress.md#구현-현황)

### 기존 후기의 피드 썸네일 (2026-12-06)

기존 후기 18개의 첫 사진은 총 약 49 MB였고, 긴 변을 800px로 줄인 JPEG 썸네일 18장은 총 약 2.4 MB였다. V38은 썸네일이 준비된 시점의 후기만 대상으로 ID 32 이하인 후기의 첫 사진 경로를 `reviews/{memberId}/thumbnails/{파일명}`으로 변환해 저장한다. 신규 사진은 프론트에서 업로드 전에 압축하므로 첫 사진을 피드에 그대로 쓴다.

### 피드·후기 조회 실행계획 (2026-11-30)

측정 절차와 전체 데이터 규모는 관리자 문서의 [실행계획 기록](admin.md#관리자-집계-실행계획-2026-11-30)을 따른다. 후기 99,999건(공개 70,095건), 사진·키워드 각 199,998건, 좋아요 280,380건을 사용했다. 피드의 다음 페이지는 `cursor=95000`에서 10개와 50개를 읽었고, 활동량이 높은 한 회원의 최근 30일 후기 14개와 공개 후기 4개가 있는 식당을 조회했다.

| 쿼리 | 수정 전 (ms) | 수정 후 (ms) | 실행계획과 결정 |
| --- | ---: | ---: | --- |
| 피드 첫 페이지 20개 | 0.140 | 0.160 | `reviews_public_feed_idx`와 식당·회원 PK 조인을 쓴다. |
| 피드 커서 10개 | 0.132 | 0.141 | `reviews_public_feed_idx`에 커서 범위를 적용한다. |
| 피드 커서 50개 | 0.341 | 0.350 | `reviews_public_feed_idx`에 커서 범위를 적용한다. |
| 첫 페이지 20개 좋아요 집계 | 0.045 | 0.019 | 건수의 Bitmap Heap Scan과 내 좋아요의 Index Only Scan을 한 번의 Index Only Scan으로 합쳤다. |
| 커서 10개 좋아요 집계 | 0.065 | 0.050 | 건수의 Bitmap Heap Scan과 내 좋아요의 Index Only Scan을 한 번의 Index Only Scan으로 합쳤다. |
| 커서 50개 좋아요 집계 | 0.071 | 0.035 | 건수의 Bitmap Heap Scan과 내 좋아요의 Index Only Scan을 한 번의 Index Only Scan으로 합쳤다. |
| 피드 커서 50개 이미지·키워드 | 0.043 | 0.045 | 이미지 인덱스와 키워드 PK를 이용해 컬렉션별로 일괄 조회한다. |
| 내 후기 목록 | 0.465 | 0.431 | `reviews_member_id_idx`와 Pick·식당 PK 조인을 쓴다. |
| 내 후기 이미지·키워드 | 0.070 | 0.063 | 이미지 인덱스와 키워드 PK로 일괄 조회한다. |
| 요약 식당 존재 확인 | 0.007 | 0.007 | 식당 PK Index Only Scan을 쓴다. |
| 요약 공개 후기 수 | 0.007 | 0.007 | `reviews_restaurant_public_idx` Index Only Scan을 쓴다. |
| 요약 최근 공개 후기 | 0.019 | 0.021 | `reviews_restaurant_public_idx`로 본문 있는 최신 ID를 구하고 PK로 읽는다. |
| 요약 상위 키워드 | 0.039 | 0.035 | 공개 후기 부분 인덱스와 키워드 PK로 집계한다. |

Hibernate SQL 로그에서 피드 10·20·50개 모두 5문장에서 4문장으로 줄었다. 내 후기 목록은 3문장, 후기 요약은 4문장이었고 표본에서 N+1은 없었다. 커서 조회와 이미지·키워드 일괄 조회, 내 후기와 식당 요약은 기존 인덱스로 충분해 유지했다. Index Only Scan의 실제 힙 접근량은 최근 쓰기와 VACUUM 상태에 따라 달라질 수 있다.

### 후기 키워드·1인당 지출 구현 결과 (2026-11-03)

- 네이버 영수증 리뷰처럼 본문 없이도 후기를 남길 수 있게 했다. 사진(1~5장)과 "이런 점이 좋았어요" 키워드(1~5개)가 필수, 본문과 1인당 지출은 선택이다.
- 키워드는 `ReviewKeyword` enum 17개(맛 → 매장 → 서비스 → 동행 순), 1인당 지출은 `SpendPerPerson` enum 4구간(1만원 미만, 1~2만원, 2~3만원, 3만원 이상)이다. 응답은 둘 다 `{code, label}`이고 키워드는 enum 선언 순서로 정렬한다. 선택지 조회 API는 두지 않았다(프론트가 enum을 고정으로 가진다).
- 키워드 누락·null·빈 배열은 사진(`REVIEW_008`)과 같은 방식으로 요청 DTO에서 빈 목록으로 바꾸고 `ReviewService`가 `REVIEW_009`("좋았던 점을 1개 이상 골라 주세요.")로 거부한다. 6개 이상과 정의되지 않은 값은 `GLOBAL_001`이다. 요청은 `Set`으로 받아 중복이 하나로 합쳐지며 개수는 합친 뒤 기준이다.
- 수정(`PATCH`)에서 `keywords`를 보내면 통째로 교체하고 빈 배열은 `REVIEW_009`다. 본문은 빈 문자열·공백을 보내면 지운다(null 저장). 1인당 지출은 보낸 값으로만 바꾸며 지우는 방법은 두지 않았다.
- DB(V34): `reviews.content` NOT NULL 해제(공백 금지 CHECK는 NULL을 통과시켜 그대로 둠), `reviews.spend_per_person` + CHECK, `review_keywords(review_id, keyword)` 복합 PK·CHECK·`ON DELETE CASCADE`. 엔티티는 `@ElementCollection Set<ReviewKeyword>`(`RecommendationSession.foodCategories`와 같은 방식, 피드 N+1은 `@BatchSize`). 기존 후기는 키워드 없이 남는다.
- 식당 후기 요약에 `topKeywords`(공개 후기 기준 상위 5개, 건수 내림차순·같으면 enum 순서)를 추가했다.
- 한줄평 1단계(앱 사용자 후기)는 본문이 있는 가장 최근 공개 후기를 쓴다. 본문 없는 후기만 있으면 사용자 후기 한줄평이 없는 것으로 보고 기존 대체 규칙을 그대로 따른다.
- 미룬 일: 키워드로 `restaurants.suitable_for_*` 채우기, 1인당 지출로 가격대 채우기, 방문 횟수.
- **임시 조치(2026-11-03).** #76 배포 직후 키워드를 보내지 않는 기존 프론트의 후기 작성이 `REVIEW_009`로 실패할 수 있어, `ReviewService.KEYWORDS_REQUIRED`를 꺼서 키워드를 0~5개 선택으로 바꿨다. 프론트가 키워드 화면을 배포하면 true로 바꿔 다시 필수로 돌린다.

### Review·피드 구현 결과 (2026-10-04)

- **후기.** `POST /api/v1/reviews`, `GET`/`PATCH`/`DELETE /api/v1/reviews/{reviewId}`. 후기는 Pick 하나당 하나이며(`REVIEW_002`), 작성하면 그 Pick이 `REVIEWED`가 된다. 취소한 Pick에는 쓸 수 없다(`PICK_004`). 삭제하면 Pick이 `SELECTED`로 돌아가 지도·캘린더에서 빠지고 다시 후기를 쓸 수 있다.
- **입력값.** 내용 1~1000자, 음식 카테고리, 동행 유형, 공개 범위(`PUBLIC`/`PRIVATE`), 이미지 URL 1~5개 필수(`imageUrls` 배열, 순서가 표시 순서. 2026-10-10 1장에서 5장으로 늘렸고, 2026-10-21 최소 1장을 필수로 했다). 누락·`null`·빈 배열은 400 `REVIEW_008`("사진을 1장 이상 첨부해 주세요."), 6장 이상이나 빈 문자열 URL은 공통 입력 오류(`GLOBAL_001`)다. 필수화 이전 후기에는 사진이 없을 수 있다. 평점은 받거나 저장하지 않는다. 음식 카테고리와 동행 유형은 추천 세션 값이 아니라 후기 작성 화면에서 사용자가 직접 고른 값이다. 그래서 선택지 조회 API는 따로 만들지 않았다.
- **나의 기록.** `GET /api/v1/me/reviews?period=week|month`. Pick 시각(`selected_at`) 기준 최근 7일·30일 후기를 최신 Pick 순으로 반환하며 공개·비공개 후기를 모두 포함한다.
- **이미지.** `POST /api/v1/reviews/images/upload-urls`에 Content-Type 목록을 보내면 10분짜리 S3 presigned PUT URL과 저장될 `imageUrl`을 돌려준다. JPEG·PNG·WebP만 허용한다(`REVIEW_005`). 후기에는 본인 경로(`reviews/{memberId}/`) 아래의 URL만 붙일 수 있다(`REVIEW_004`). 버킷이 설정되지 않았으면 발급을 `REVIEW_006`(503)으로 거부한다. 후기에서 뺀 이미지의 S3 객체는 지우지 않는다. 이후 크기 요청 형식을 추가했다. [현재 이미지 업로드 규칙](#현재-이미지-업로드-규칙)
- **공개 피드.** `GET /api/v1/feed?cursor&size`. `PUBLIC` 후기만 최신순으로 내려준다. 커서는 이전 응답의 `nextCursor`(마지막 `reviewId`)이고 `null`이면 마지막 페이지다. 크기는 1~50, 기본 20이다. 인증이 필요하며 항목마다 `likeCount`와 `likedByMe`를 준다. 카드의 `thumbnailUrl`은 저장된 별도 썸네일을 우선하고, 없으면 후기 첫 사진을 사용한다. 사진도 없으면 `null`이다. `imageUrls`에는 후기 사진 URL을 표시 순서대로 담는다.
- **후기 사진 수정 제한.** 사진은 후기 작성 시에만 1~5장 등록할 수 있다. 후기 수정은 내용·음식 카테고리·동행 유형·공개 범위만 허용하며, `imageUrls`가 포함된 수정 요청은 400 `REVIEW_007`("이미지는 수정할 수 없습니다.")로 거부한다.
- **좋아요.** `POST`/`DELETE /api/v1/reviews/{reviewId}/likes`. 공개 후기에만 누를 수 있다. 본인의 비공개 후기는 `REVIEW_003`(409), 남의 비공개 후기는 존재를 알리지 않도록 `REVIEW_001`(404)이다. 여러 번 눌러도 한 번으로 세며, 동시 요청은 DB 유니크 제약과 `ON CONFLICT DO NOTHING`으로 처리한다.
- **식당별 후기 요약.** `GET /api/v1/restaurants/{restaurantId}/review-summary`. 공개 후기 수와 대표 한줄평을 돌려준다. 인증이 필요 없다. 후기가 없으면 0건·`"후기가 없습니다."`다.
- **한줄평.** 탐색 스팟의 `oneLineIntro`와 후기 요약의 `oneLineReview`는 같은 규칙을 쓴다. 식당별 가장 최근 공개 후기의 첫 줄이며 50자를 넘으면 잘라 말줄임표를 붙인다. 선정 규칙은 임시이며 [progress.md](../progress.md) 21번에서 확정한다. 탐색 스팟 `oneLineIntro`는 2026-10-21부터 공개 후기가 없으면 운영자 한줄평(`discovery_spot_restaurants.one_line_intro`, V32에서 23곳 갱신)을, 그것도 없으면 `"후기가 없습니다."`를 내려준다. 식당 상세(`GET /api/v1/restaurants/{id}`)의 `oneLineReview`도 같은 순서를 쓴다(앱의 "picker들의 한줄평"은 상세 화면에만 보이므로). 탐색 스팟이 아닌 식당은 운영자 한줄평이 없어 기존과 같다.
- **스키마.** V19에 `reviews`, `review_images`, `review_likes`를 추가했다. 이미지와 좋아요는 후기 삭제 시 함께 지워진다. V27에서 사용하지 않는 `reviews.rating` 컬럼과 제약을 제거했다.
