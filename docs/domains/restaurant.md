# 식당

코드: `src/main/java/com/pickeat/pickeatbackend/domain/restaurant/`. 이 도메인의 현재 규칙과 결정 기록이다. 진행 현황은 [progress.md](../progress.md), API 명세 원본은 Notion BE > API SPECIFICATION이다.

## 현재 규칙

- 추천 후보는 Google Places 주변 검색(nearby search)에서 가져온다.
- Google에서 영구 폐업 또는 Place Details 404를 확인한 식당은 추천 후보에서 제외한다. 영업 재개 확인 시 Google 자동 제외만 해제한다. 검색에서 임시 휴업을 확인하면 해당 추천 요청에서만 제외한다.
- 서울의 Google 출처 식당은 일주일에 한 번 행정안전부 일반음식점 인허가 데이터와 비교한다. 같은 주소·이름의 인허가가 모두 폐업이면 관리자 "폐업 의심" 목록에 올리고, 관리자가 확인한 식당만 추천에서 뺀다.
- 서비스는 안정적인 내부 ID, Pick, 후기, 외부 데이터 갱신에 필요한 최소한의 식당 스냅샷만 저장한다.
- `GOOGLE`과 `CURATED`는 `data_provider`로 구분해서 기록한다.
- 큐레이션 데이터는 초기 탐색 경험 전용이다: 신사·혜화·서촌·한남·종로 각 5곳씩 총 25곳.
- Google 평점과 향후 Pick Eat 자체 평점은 의미와 갱신 정책이 달라서 분리해서 관리한다.
- 예외: `GET /api/v1/restaurants/**`는 인증 없이 접근 가능하다. 식당 상세는 민감 정보가 아니고, 공유 링크는 비로그인 사용자도 열 수 있어야 한다. 식당별 후기 요약(`GET /api/v1/restaurants/{id}/review-summary`)도 이 경로 아래라 인증 없이 조회한다. 식당 관련 쓰기/변경 작업은 여전히 인증이 필요하다.
- Google 데이터·사진을 응답에 담으면 출처를 함께 내려준다. 식당 상세·추천 항목의 `dataAttribution`("Google Maps"/null), 사진 촬영자는 `GET /api/v1/restaurants/{id}/photo/attributions`(2026-11-09, #80).

### Google Nearby Search 카테고리 선처리 (2026-09-20)

`GooglePlacesClient.findNearbyRestaurants()`는 이제 `includedPrimaryTypes`를 호출자가 넘긴다. 추천 요청에 카테고리가 있으면 `FoodCategory.toGooglePrimaryTypes()`(M1-2 매핑표의 역방향)로 구체적인 Google 하위 타입 목록을 만들어 넘기고, 카테고리가 없으면 `Set.of("restaurant")`로 광범위하게 요청한다.

- Google Nearby Search는 한 번 호출에 최대 20개까지만 반환하고, 이건 "반경 안 전체를 찾은 뒤 자르는" 게 아니라 Google이 자기 랭킹(`POPULARITY`/`DISTANCE`) 기준으로 골라주는 상위 20개다.
- `includedPrimaryTypes`를 카테고리에 맞게 좁히면 이 20개 슬롯이 hotel·halal_restaurant처럼 어차피 제외할 타입에 낭비되지 않고 관련 있는 후보로 채워진다.
- 추천 후보는 DB에서 검색 반경 안의 유효 후보를 먼저 조회하고, 합계가 10개 미만이거나 요청한 카테고리 중 5개 미만인 카테고리가 있을 때만 부족한 카테고리를 Google Nearby Search로 보충해 upsert한 뒤 다시 조회한다(2026-09-22 개편, 2026-10-04 카테고리별 기준 추가). 초기 계약이던 "매 요청 Google 호출"은 폐기했다.

### Google upsert 정책 (M1-3, 2026-09-20)

- `google_place_id` 기준으로 조회 후 있으면 갱신, 없으면 생성한다 — 동일 Place ID로 중복 레코드가 생기지 않는다.
- 외부 필드(이름·주소·좌표·평점·평점 수)는 매 upsert마다 최신 응답 값으로 덮어쓰고 `external_data_refreshed_at`을 갱신한다.
- 큐레이션 필드(`suitable_for_*`)는 내부 편집 값이라 Google 갱신이 절대 건드리지 않는다.
- 이번 응답에 유형이 없으면 기존 `food_category`를 그대로 유지한다 — 애매한 응답 하나 때문에 이미 알고 있는 분류를 지우지 않는다.
- 기존 6개 명시 카테고리에 매핑되지 않더라도 Google Food and Drink 허용 목록에 포함된 유형은 `OTHER`로 저장한다. 알려지지 않은 타입과 비음식 장소는 `OTHER`로 자동 편입하지 않고 제외한다.

### 외부 지도 링크 URL 형식 (M1-5, 2026-09-20)

네이버·카카오 모두 우리가 갖고 있는 Google Place ID로 바로 열리는 링크를 지원하지 않는다. 두 서비스 다 이름 검색에 의존하는데, 동명 지점(체인점 등) 오매칭을 줄이려고 좌표를 지도 중심/핀 좌표로 함께 넘긴다.

- 카카오맵: `https://map.kakao.com/link/map/{이름},{위도},{경도}` — 카카오가 공식 지원하는 "핀 공유" 링크 형식으로, 좌표가 핀 위치를 직접 결정한다.
- 네이버지도: `https://map.naver.com/p/search/{이름}?c={경도},{위도},15,0,0,0,dh` — 검색 결과 자체는 이름 기준이지만 `c` 파라미터로 지도 중심을 좌표에 고정한다. 네이버는 카카오만큼 좌표 전용 핀 링크를 공식 제공하지 않아 차선책이다.
- 이름은 경로 세그먼트라 `URLEncoder`의 `+`(공백)를 `%20`으로 치환해서 인코딩한다.

### Google primaryType → FoodCategory 매핑 (M1-2, 2026-09-20 검증)

연남·한남·서촌·신사·논현 5곳에서 실제 `searchNearby` 호출로 얻은 약 99개 표본(반경 800m, `POPULARITY` 정렬)으로 검증했다. 코드의 `FoodCategory.fromGooglePrimaryType()`과 항상 동일하게 유지한다.

| FoodCategory | Google primaryType |
|---|---|
| KOREAN | `korean_restaurant`, `korean_barbecue_restaurant`, `chicken_restaurant`, `chicken_wings_restaurant`, `seafood_restaurant`, `noodle_shop` |
| JAPANESE | `japanese_restaurant`, `ramen_restaurant`, `japanese_curry_restaurant`, `japanese_izakaya_restaurant`, `sushi_restaurant`, `tonkatsu_restaurant`, `yakiniku_restaurant`, `yakitori_restaurant` |
| CHINESE | `chinese_restaurant`, `cantonese_restaurant`, `chinese_noodle_restaurant`, `dim_sum_restaurant`, `dumpling_restaurant`, `hot_pot_restaurant`, `taiwanese_restaurant` |
| WESTERN | `western_restaurant`, `italian_restaurant`, `european_restaurant`, `sandwich_shop`, `brunch_restaurant`, `fast_food_restaurant`, `hamburger_restaurant`, `pizza_restaurant`, `hot_dog_restaurant` |
| CAFE_DESSERT | `cafe`, `dessert_shop`, `coffee_shop`, `ice_cream_shop`, `pastry_shop`, `acai_shop` |
| PUB_BAR | `bar`, `pub`, `wine_bar`, `cocktail_bar`, `sports_club`, `gastropub`, `brewpub`, `brewery`, `lounge_bar`, `hookah_bar`, `irish_pub`, `beer_garden`, `bar_and_grill`, `sports_bar` |
| OTHER | `afghani_restaurant`, `african_restaurant`, `american_restaurant`, `argentinian_restaurant`, `asian_fusion_restaurant`, `asian_restaurant`, `australian_restaurant`, `austrian_restaurant`, `bangladeshi_restaurant`, `barbecue_restaurant`, `basque_restaurant`, `bavarian_restaurant`, `belgian_restaurant`, `brazilian_restaurant`, `british_restaurant`, `burmese_restaurant`, `cajun_restaurant`, `cambodian_restaurant`, `caribbean_restaurant`, `chilean_restaurant`, `colombian_restaurant`, `croatian_restaurant`, `cuban_restaurant`, `czech_restaurant`, `danish_restaurant`, `dutch_restaurant`, `eastern_european_restaurant`, `ethiopian_restaurant`, `filipino_restaurant`, `french_restaurant`, `fusion_restaurant`, `german_restaurant`, `greek_restaurant`, `hawaiian_restaurant`, `indian_restaurant`, `indonesian_restaurant`, `irish_restaurant`, `israeli_restaurant`, `latin_american_restaurant`, `lebanese_restaurant`, `malaysian_restaurant`, `mediterranean_restaurant`, `mexican_restaurant`, `middle_eastern_restaurant`, `mongolian_barbecue_restaurant`, `moroccan_restaurant`, `pakistani_restaurant`, `persian_restaurant`, `peruvian_restaurant`, `polish_restaurant`, `portuguese_restaurant`, `romanian_restaurant`, `russian_restaurant`, `scandinavian_restaurant`, `south_american_restaurant`, `south_indian_restaurant`, `spanish_restaurant`, `sri_lankan_restaurant`, `steak_house`, `swiss_restaurant`, `thai_restaurant`, `tex_mex_restaurant`, `shawarma_restaurant`, `tibetan_restaurant`, `turkish_restaurant`, `ukrainian_restaurant`, `vietnamese_restaurant` |

미매핑 유형 정책은 2026-09-22에 변경했다. 기존 6개 카테고리 밖의 멕시칸·태국·인도·베트남·아시안 등 Google Food and Drink 타입은 `OTHER`로 분류한다. `cat_cafe`, `dog_cafe`, `hotel` 등 명시 제외 타입과 Food and Drink 허용 목록에 없는 알려지지 않은 타입은 제외한다. Google 타입 목록이 바뀌어도 임의의 신규 타입이 자동으로 `OTHER`에 들어가지 않도록 허용 목록을 코드와 문서에서 함께 관리한다.

표본에서 확인한 데이터 품질 지표:
- 검색 성공률: 5개 지역 모두 결과 반환 (5/5).
- 평점 노출률: 결과의 약 100%.
- 영업시간 노출률: 결과의 약 93%.
- 오매칭: `includedTypes: ["restaurant"]` 실측 당시 `hotel`이 반복적으로 섞여 나옴 (호텔 부속 식당이 호텔 장소로 색인된 경우) — 음식 카테고리가 아니므로 제외. 현재 구현은 주 유형만 거르는 `includedPrimaryTypes`를 사용한다.

## 결정 기록 (최신순)

구현 당시의 판단과 결과다. 현재 규칙과 다르면 현재 규칙이 우선이다.

### 인허가 데이터로 폐업 의심 식당 찾기 — 서울 (2026-12-22)

- 문제: Google이 폐업을 모르는 경우가 많다. 홍대 반경 1km의 카페가 아닌 식당 163곳 중 무작위 100곳을 인허가 데이터와 비교하니 83곳은 영업, 6곳은 폐업 의심, 11곳은 확인할 수 없었다. 폐업 의심 6곳 모두 Google 지도에는 폐업 표시가 없었다. 네이버·카카오까지 확인해 5곳을 추천에서 뺐고, 1곳은 카카오에 영업 중으로 나와 남겨 두었다.
- 데이터: 공공데이터포털 "행정안전부 식품 일반음식점 조회서비스"(15154916). 매일 갱신, 2일 전 기준, 이용 제한 없음, 개발계정 하루 3,000건. 서울 인허가만 54만 건이라 통째로 받지 않고 식당 주소로 하나씩 조회한다.
- 매일 05:00(KST)에 서울 식당을 `id % 7`로 나눠 한 묶음씩 확인한다. 진행 상태를 따로 저장하지 않는 대신, 그날 서버가 꺼져 있거나 조회가 실패한 식당은 다음 주에 확인한다.
- 비교: 도로명 주소와 건물 번호가 같고 이름이 같거나 한쪽이 다른 쪽을 포함하면 같은 식당으로 본다. 도로명이 없으면 지번으로 비교한다. 하나라도 폐업이 아니면 영업 중으로 본다. 같은 구에 같은 이름의 영업 중인 인허가가 있으면 이전했거나 다른 지점일 수 있어 그 주소를 함께 보여 준다.
- 자동으로 빼지 않는 이유: 이름·주소 표기 차이로 틀릴 수 있다. 마포구 식당 368곳으로 시험하니 19곳이 의심으로 나왔고, 그중 "플레이그라운드"는 같은 자리에 "이에스씨플레이그라운드"라는 이름으로 영업 허가가 남아 있었다.
- 한계: 카페·패스트푸드에 많은 휴게음식점 허가는 보지 않는다. 일반음식점을 폐업하고 휴게음식점으로 다시 허가받은 곳은 영업 중이어도 의심으로 나온다. 주소가 영어이거나 어순이 다르거나 이름이 외국어뿐이면 확인하지 못한다(마포구 표본 368곳 중 106곳).
- 관리자 판정은 되돌리는 화면이 없다. 되돌리기는 [OPERATIONS.md](../OPERATIONS.md) SQL을 쓴다.

### CURATED 식당의 Google 덮어쓰기 방지 (2026-12-22)

- 추천의 Google 보충에서 CURATED 식당이 검색되면 전화번호·영업시간 텍스트·주차만 보호하고 이름·카테고리·주소·좌표·평점은 Google 값으로 바꾸고 있었다. 운영자가 넣은 값은 모두 유지하도록 고쳤다.
- 가격대, 구조화 영업시간(`opening_week_minutes`), 비어 있는 적합도는 계속 Google 값을 쓴다. 시드에 없는 값이라 막으면 가격 조건에서 빠지고 영업시간 미확인으로 순위가 밀린다.
- 이미 덮인 값은 이 변경으로 돌아오지 않는다. 배포 뒤 운영 25곳을 `curated/discovery-spots.csv`와 비교해 필요하면 새 마이그레이션으로 고친다.

### 누락된 Google 하위 유형 분류 및 기존 데이터 보정 (2026-12-07)

- 운영에서 10월 7일~11월 28일 유입된 식당 중 제외되지 않았고 기본 음식 카테고리가 비어 있는 217곳을 확인했다. Place Details 조회는 217곳 모두 성공했다. 반환된 주 유형이 매핑에 없었고 이름 키워드로도 분류되지 않아 추천 후보에서 빠졌다.
- 관찰된 8개 유형을 추가했다. `coffee_shop` 166곳, `ice_cream_shop` 39곳, `pastry_shop` 5곳, `acai_shop` 1곳은 `CAFE_DESSERT`, `sports_bar` 2곳은 `PUB_BAR`, `hot_dog_restaurant` 2곳은 패스트푸드·햄버거와 같은 `WESTERN`, `tex_mex_restaurant`와 `shawarma_restaurant` 각 1곳은 `OTHER`로 분류한다.
- V39는 217개 Place ID로 일치하는 행의 `food_category IS NULL`인 경우만 분류한다. 기존 기본 카테고리와 보조 카테고리를 보존한다.
- Nearby 보충 검색은 부족한 카테고리의 유형을 합쳐 50개씩 호출한다. 유형 수는 한식 6→6, 일식 8→8, 중식 7→7, 양식 8→9, 카페·디저트 2→6, 주점 13→14, 기타 65→67이다. 단일 카테고리는 기타가 2회, 나머지는 1회로 유지된다. 7개를 모두 보충할 때 109→117개로 3회가 유지된다.
- 비어 있지 않은 카테고리 조합 127개를 전수 계산했다. 9개 조합에서 100개 경계를 넘어 Nearby 호출이 2→3회로 늘어난다. 모두 기타를 포함하며 변경 전 94~100개, 변경 후 101~104개다. 예를 들어 기타·한식·일식·중식·주점은 99→102개다. 50개 경계를 새로 넘는 조합은 없다.

### 추천의 Google 보충 동시 갱신 (2026-12-04)

- 같은 식당을 동시에 갱신할 때 이전 갱신 시각 비교로 추천 전체가 실패해 낙관적 잠금을 제거했다. 변경된 컬럼만 갱신하므로 영업 상태 판정이 바뀌지 않은 요청은 제외 시각과 사유를 쓰지 않는다.
- 운영자 제외 직전에 읽은 식당을 Google 판정으로 곧바로 제외하거나 복구하면 새 운영자 판정을 덮을 수 있다. 현재 규모에서는 이 경쟁을 허용한다. 문제가 되면 해당 행만 잠근 뒤 제외 사유를 다시 읽는다.

### Google 영업 상태에 따른 추천 제외 (2026-12-04)

- 추천은 DB 후보가 부족할 때만 Google을 검색한다. 검색 응답 필드에 영업 상태가 없었고, 폐업한 식당은 검색에서도 거의 반환되지 않아 DB 후보에 남았다. 운영 식당 4,903개 중 4,537개는 외부 데이터 갱신 후 30일이 지났다. 2026-12-04 무작위 20곳의 Place Details 표본에서는 19곳이 `OPERATIONAL`, 1곳이 `CLOSED_PERMANENTLY`였다.
- Nearby·Text Search에 `places.businessStatus`를 추가했다. 영구 폐업은 `GOOGLE_CLOSED_PERMANENTLY`로 기록한다. 임시 휴업은 이번 추천에서만 빼고, 상태가 없으면 기존 판정을 유지한다. 동일 요청에서 같은 Place ID의 응답이 엇갈리면 영구 폐업, 임시 휴업 순으로 우선한다. 영업시간 정보가 없을 때의 추천 판단은 기존과 같다.
- 매일 04:00(KST)에 Google 출처 식당을 미확인·오래된 순서로 최대 130곳 확인한다. 자동 제외 식당도 재확인한다. `404 NOT_FOUND`는 `GOOGLE_NOT_FOUND`로 제외한다. 성공 또는 404면 `external_data_refreshed_at`으로 차례를 넘기고, 다른 오류는 다음 실행에서 다시 시도할 수 있게 둔다.
- `OPERATIONAL`로 확인되면 두 Google 자동 사유에 한해 제외를 해제한다. 운영자가 기록한 제외 사유는 유지하며 식당·Pick·후기 행은 보존한다. 전환 시 식당 ID, Place ID, 이전·새 제외 사유와 확인한 상태를 로그에 남긴다.
- 영업 상태만 요청하는 Place Details는 Pro SKU로, 1,000건당 $17이고 월 5,000건이 무료다. 하루 130건이면 30일에 3,900건, 31일에 4,030건이다. Nearby·Text Search는 기존 Enterprise + Atmosphere 등급을 유지한다. [Google Places 필드별 SKU](https://developers.google.com/maps/documentation/places/web-service/data-fields) · [Google Maps Platform 가격표](https://developers.google.com/maps/billing-and-pricing/pricing)

### Google 식당 사진 연동 (2026-10-08)

- 문제: 사진이 있는 식당은 탐색 스팟 25곳뿐이었다. 추천에 나오는 Google 출처 식당은 사진을 받아오지 않아 프론트에서 대부분 이미지가 비어 있었다.
- `GET /api/v1/restaurants/{id}/photo`를 추가했다. Google Places에서 대표 사진의 임시 주소를 받아 302로 넘겨준다. API 키를 프론트에 노출할 수 없어서 백엔드를 거친다.
- 자체 이미지(`representative_image_url`)가 없고 Google 장소 ID가 있는 식당은 식당 상세·추천 결과의 `representativeImageUrl`로 이 API 주소를 내려준다. Google에 사진이 실제로 있는지는 응답 시점에 알 수 없어서, 사진이 없는 식당은 이 주소가 404 `RESTAURANT_002`를 응답한다. 프론트는 이미지 로드 실패 시 기본 이미지를 보여줘야 한다.
- Google 약관상 사진 이름(`photos[].name`)은 저장할 수 없고 만료된다. 그래서 DB에 저장하지 않고, 요청마다 Place Details(`photos` 필드만)로 이름을 새로 받은 뒤 Place Photo로 주소를 받는다. 이미 DB에 있던 식당도 별도 작업 없이 사진이 나온다.
- 비용: 사진 조회 1회마다 Place Details 1회와 Place Photo 1회를 호출한다. 호출을 줄이려고 받은 주소(사진 없음 포함)를 서버 메모리에 30분, 브라우저에 30분(`Cache-Control`) 기억한다. 사진 크기는 가로 최대 800px이다.
- 2026-10-08 추가: 식당 상세에서는 사진을 3장까지 보여준다. 사진 API가 `index`(0~2)를 받고, 식당 상세 응답에 `imageUrls`를 추가했다. 자체 이미지가 있으면 그것이 첫 번째이고 나머지를 Google 사진으로 채운다. 추천 목록은 비용 때문에 1장을 유지한다. 사진 한 장마다 Place Photo 요금이 붙으므로 상세를 열 때마다 최대 2건이 더 든다.
- 한계: 캐시는 인스턴스 메모리라 재시작하면 비워진다. 인증 없는 API라 식당 ID를 바꿔 가며 호출하면 Google 요금이 늘 수 있다. Google Cloud 콘솔에서 Places API 일일 할당량 상한을 걸어 두어야 한다.

### 이름 키워드로 음식 카테고리 보정 (2026-10-08)

- 문제: Google이 주는 유형이 실제 음식과 다른 식당이 있다. 운영에서 "더샤브칼국수", "송도장어촌", "호우양꼬치"가 일식으로 추천됐다. 더샤브칼국수는 Google 유형이 `japanese_restaurant`뿐이라 유형 매핑을 바꿔서는 고칠 수 없다.
- 식당 이름에 키워드가 있으면 Google 유형보다 그 카테고리를 우선한다(`FoodCategoryNameOverride`). 키워드는 `src/main/resources/curated/category-name-keywords.txt`에서 관리한다. 칼국수·게장·찜닭·장어 등은 한식, 양꼬치·마라탕 등은 중식이다. "샤브"는 키워드로 쓰지 않는다.
- Google에서 식당을 받아 저장할 때 적용한다. 이미 저장된 Google 출처 식당은 V22 마이그레이션으로 한 번 고쳤다. 탐색 스팟(CURATED)은 대상이 아니다.
- 한계: 이름에 키워드가 들어가기만 하면 걸린다. "장어덮밥"을 파는 일식집도 한식이 된다. 키워드 파일을 고쳐도 이미 저장된 식당은 Google에서 다시 받아올 때까지 그대로라, 기존 식당까지 바꾸려면 마이그레이션을 추가해야 한다.

### 카테고리 키워드 확장과 보조 카테고리 (2026-10-08)

- 이름 키워드 보정을 전체 카테고리(한식·중식·일식·양식·카페·주점·기타)로 넓혔다. Google이 `restaurant`로만 주는 식당도 이름에 키워드가 있으면 분류된다.
- 팀 결정: 이자카야는 일식과 주점 둘 다, 치킨은 한식과 주점 둘 다. 돈까스는 한식, 돈카츠는 일식. 만두는 한식, 딤섬은 중식. 횟집·물회·막회는 한식, 스시·초밥은 일식.
- 두 카테고리에 걸치는 식당을 위해 `restaurants.secondary_food_category`를 추가했다(V23). 추천 후보를 고를 때 요청 카테고리가 첫 번째나 보조 카테고리 중 하나와 맞으면 포함한다. 응답의 `foodCategory`는 항상 첫 번째 카테고리다.
- 여러 키워드가 걸리면 가장 긴 키워드를 따른다(쌀국수 > 국수, 타코야끼 > 타코). "샤브", "죽", "오리", "회"처럼 다른 단어에 섞이기 쉬운 말은 키워드로 쓰지 않는다.
- 이미 저장된 Google 출처 식당은 V23에서 같은 규칙으로 다시 분류했다.

### 식당 신고와 추천 제외 (2026-10-08)

- 추천받은 식당이 폐업했거나 정보가 틀린 경우 사용자가 `POST /api/v1/restaurants/{id}/reports`로 신고한다. 사유는 `CLOSED`·`WRONG_INFO`·`WRONG_CATEGORY`·`OTHER`, 메모는 선택(300자).
- 신고는 즉시 반영하지 않는다. 한 사람의 신고로 식당이 사라지면 장난·실수에 취약하고, 신고 수 기준 자동 제외는 사용자 수가 적은 지금은 기준을 잡기 어렵다. 운영자가 확인한 뒤 SQL로 처리한다(docs/OPERATIONS.md).
- 받아들인 신고는 식당 행에 `excluded_at`을 남기고 추천 후보 조회 SQL에서 뺀다. 식당 행을 지우지 않는 이유는 Pick·후기가 식당을 참조하고, Google 보충이 같은 Place ID를 다시 넣어도 제외 상태가 유지돼야 하기 때문이다.
- 같은 사람이 같은 식당을 검토 전에 다시 신고하면 409 `RESTAURANT_003`(부분 유니크 인덱스로도 막는다). 검토가 끝나면 다시 신고할 수 있다.
- 세션 안에서만 유효한 "다른 식당 보기"(제외 사유 `DISTANCE_TOO_FAR` 등)와는 별개다. 그쪽은 취향 피드백, 신고는 데이터 오류다.
