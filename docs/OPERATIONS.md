# 운영 작업

EC2에 접속한 뒤(`ssh ubuntu@api.pickeat.kr` 또는 AWS 콘솔 → EC2 → 연결 → EC2 Instance Connect) 실행한다.
DB 접속은 아래 한 줄로 연다.

```bash
sudo docker exec -it pickeat-postgres psql -U pick_eat -d pick_eat
```

## 식당 신고 검토

사용자가 `POST /api/v1/restaurants/{id}/reports`로 남긴 신고는 `PENDING`으로 쌓이고, 운영자가 확인하기 전에는 추천에 영향이 없다.
일주일에 한 번 정도 확인한다.

### 1. 검토할 신고 보기

식당별로 묶어 신고가 많은 순서로 본다.

```sql
SELECT r.id AS restaurant_id, r.name, r.address, r.google_place_id,
       COUNT(*) AS reports,
       STRING_AGG(DISTINCT rr.reason, ',') AS reasons,
       STRING_AGG(rr.detail, ' / ') FILTER (WHERE rr.detail IS NOT NULL) AS details,
       MIN(rr.created_at) AS first_reported_at
FROM restaurant_reports rr
JOIN restaurants r ON r.id = rr.restaurant_id
WHERE rr.status = 'PENDING'
GROUP BY r.id
ORDER BY reports DESC, first_reported_at;
```

네이버·카카오 지도나 Google 지도(`https://www.google.com/maps/place/?q=place_id:<google_place_id>`)에서 실제 상태를 확인한다.

### 2-a. 폐업 등이 맞으면: 추천에서 빼고 신고를 받아들인다

```sql
BEGIN;
UPDATE restaurants
SET excluded_at = now(), excluded_reason = '폐업 확인 (2026-10-08 신고 검토)'
WHERE id = :restaurant_id;

UPDATE restaurant_reports
SET status = 'ACCEPTED', reviewed_at = now()
WHERE restaurant_id = :restaurant_id AND status = 'PENDING';
COMMIT;
```

`excluded_at`이 찍힌 식당은 추천 후보 조회(`Restaurant.findWithinRadius`)에서 빠진다. 앱은 Google 자동 판정에도 두 제외 컬럼을 사용한다. 운영자 메모에는 자동 판정 전용 사유 `GOOGLE_CLOSED_PERMANENTLY`, `GOOGLE_NOT_FOUND`를 쓰지 않는다. Google 갱신은 조회 시점에 확인한 운영자 제외 사유를 유지한다. 단, 앱이 식당을 읽은 직후 수동 제외가 기록되고 같은 갱신이 Google 판정으로 제외 상태를 바꾸면 운영자 사유가 덮이거나 제외가 풀릴 수 있다.
식당 상세·Pick 기록·후기는 그대로 보인다.

정보 오류(`WRONG_INFO`·`WRONG_CATEGORY`)는 빼지 않고 값을 고친 뒤 `ACCEPTED`로 닫아도 된다.

```sql
UPDATE restaurants SET food_category = 'KOREAN', secondary_food_category = NULL WHERE id = :restaurant_id;
```

### 2-b. 사실이 아니면: 신고만 닫는다

```sql
UPDATE restaurant_reports
SET status = 'REJECTED', reviewed_at = now()
WHERE restaurant_id = :restaurant_id AND status = 'PENDING';
```

### 되돌리기 (다시 영업하는 경우)

```sql
UPDATE restaurants SET excluded_at = NULL, excluded_reason = NULL WHERE id = :restaurant_id;
```

### 지금 빠져 있는 식당 보기

```sql
SELECT id, name, address, excluded_at, excluded_reason
FROM restaurants
WHERE excluded_at IS NOT NULL
ORDER BY excluded_at DESC;
```

## 폐업 의심 식당 확인

서울 식당을 매일 05:00(KST)에 7분의 1씩 인허가 데이터와 비교한다. 결과는 관리자 화면의 "폐업 의심"에 쌓인다. 일주일에 한 번 정도 확인한다.

1. 네이버·카카오·Google 지도 링크로 실제 영업 여부를 본다. 카페·패스트푸드는 휴게음식점으로 다시 허가받아 영업 중일 수 있다.
2. 문을 닫았으면 "폐업 확인"을 누른다. 추천에서 바로 빠지고 식당 상세·Pick·후기는 남는다.
3. 영업 중이면 "영업 중"을 누른다. 같은 인허가로는 다시 올라오지 않는다.

잘못 눌렀으면 아래 SQL로 목록에 되돌린다.

```sql
BEGIN;
UPDATE restaurants SET excluded_at = NULL, excluded_reason = NULL
WHERE id = :restaurant_id AND excluded_reason LIKE '폐업 확인 (%인허가 대조)';

UPDATE restaurant_closure_candidates SET status = 'PENDING', reviewed_at = NULL
WHERE restaurant_id = :restaurant_id AND status <> 'PENDING';
COMMIT;
```

- 인증키는 `DATA_GO_KR_SERVICE_KEY`다. 비어 있으면 작업을 건너뛰고 경고 로그만 남긴다. `LICENCE_CLOSURE_CHECK_ENABLED=false`로 끄고 `LICENCE_CLOSURE_CHECK_CRON`으로 시각을 바꾼다. 로컬 프로필과 Gradle 테스트에서는 꺼져 있다.
- 실행 결과는 `인허가 폐업 점검 완료` 로그에 대상·의심·못맞춤·실패 수로 남는다. 5번 연속 실패하면 그날은 멈춘다.

## 탈퇴 회원 사진 삭제 실패

로그에 `탈퇴 회원 사진 삭제 실패 memberId=<번호>`가 남으면 DB는 지워졌고 S3 사진만 남은 상태다. 사진을 지우는 도중 서버가 꺼졌으면 실패 로그 없이 `회원 탈퇴 완료, 사진 삭제 시작`만 남는다. 권한 오류면 [DEPLOYMENT.md](DEPLOYMENT.md)의 S3 권한을 먼저 확인한다. 그다음 아래 순서로 그 회원의 폴더 두 개를 지운다. 번호 뒤의 `/`를 빠뜨리면 다른 회원 사진까지 지워진다.

1. DB에 그 회원이 없는지 확인한다. 한 행이라도 나오면 멈춘다: `SELECT id FROM members WHERE id = <번호>;`
2. `--dryrun`으로 지울 파일을 먼저 본다.
3. 맞으면 `--dryrun`을 빼고 다시 실행한다.

```bash
aws s3 rm --recursive --dryrun "s3://<버킷>/reviews/<번호>/"
aws s3 rm --recursive --dryrun "s3://<버킷>/profiles/<번호>/"
```

## Google 영업 상태 재확인

운영 기본값은 매일 04:00(KST), 최대 130건이다. Google 출처의 Place ID가 있는 식당 중 추천에 남아 있거나 Google이 자동 제외한 식당을 확인한다.
미확인 식당부터 조회하고 이후에는 `external_data_refreshed_at`이 오래된 순서로 처리한다. 영구 폐업과 Details 404는 각각 `GOOGLE_CLOSED_PERMANENTLY`, `GOOGLE_NOT_FOUND`로 기록한다.
영업을 재개하면 Google 자동 제외만 해제한다. 수동으로 해제하려면 위의 되돌리기 SQL을 실행한다. Google이 계속 폐업 또는 404를 반환하면 다음 확인 때 다시 자동 제외될 수 있다.

- `RESTAURANT_STATUS_REFRESH_ENABLED`로 작업을 끄고, `RESTAURANT_STATUS_REFRESH_DAILY_LIMIT`과 `RESTAURANT_STATUS_REFRESH_CRON`으로 한도와 실행 시각을 바꾼다. 로컬 프로필과 Gradle 테스트에서는 꺼져 있다.
- 관리자 운영 상태에서 `status_details` 호출 수와 무료 한도 차감 전 예상 비용을 확인한다. Pro SKU 무료 한도는 동일 SKU의 다른 사용량과 합산되며, 기본 한도에서 작업 자체의 사용량은 31일 기준 최대 4,030건이다.
- 운영 로그에 식당 ID, Place ID, 이전·새 제외 사유와 확인한 상태가 남는다. 404 이외 호출 오류는 해당 식당의 확인 시각을 갱신하지 않아 다음 실행에서 재시도할 수 있다.
