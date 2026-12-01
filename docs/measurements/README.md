# 추천 후보 측정 하네스

Google Places가 돌려주는 추천 후보의 유형 분포(쏠림)를 같은 조건으로 다시 재는 도구다. 추천 API 결과가 아니라 **Google 후보 단계**의 값이다. 코드는 `src/measure/`, 기본 `./gradlew test`에는 들어가지 않아 Google을 부르지 않는다.

## 실행

```bash
# 재현 모드(기본): 저장된 스냅숏만 읽어 집계한다. Google 호출 0번, 비용 0
./gradlew measureCandidates                                   # 가장 최근 스냅숏, 모든 지역
./gradlew measureCandidates -Pregion=hongdae -Pcompanion=solo -Psnapshot=2026-12-01-solo

# 실제 호출 모드: Google을 불러 새 스냅숏을 저장한 뒤 같은 방식으로 집계한다
./gradlew measureCandidates -Plive=true -Pregion=hongdae      # 키: .local/google-key (-PkeyFile로 변경)
```

- 실제 호출 모드는 시작 전에 예상 호출 수와 비용을 출력하고, 한도(`maxCalls`, 기본 30번)를 넘으면 호출 없이 멈춘다. 한도는 `-PmaxCalls=`로 바꾼다.
- 호출 수 = 지역 수 × (Nearby 1번 + 검색어 수). 단가는 호출당 $0.04(Nearby·Text Search Enterprise + Atmosphere).
- 새 스냅숏 이름은 기본 `날짜-동행`이고, 이미 있는 스냅숏은 덮어쓰지 않는다.
- API 키 파일은 `.local/`에 두고 커밋하지 않는다.

## 입력과 출력

- 조건은 [candidates.json](candidates.json) 하나에 모은다. 지역 좌표, 반경, 동행별 장소 유형·검색어, 시드, 추출 개수, 호출 한도, 단가. 기본값은 2026-11-09 실험 조건이다.
- 스냅숏 `snapshots/{이름}/{지역}-{동행}.json`에는 측정 조건과 호출별 `place_id`·`primaryType`·반경 안 여부만 저장한다. Google 약관상 이름·주소·평점 같은 장소 정보는 저장소에 남길 수 없기 때문이다. 집계에는 이 세 값이면 충분하다.
- 출력은 docs에 그대로 붙일 수 있는 표다.
  - 주 지표: 중복 제거한 전체 후보의 유형 분포(가장 많은 유형과 개수·비율, 유형 수, 반경 밖 후보 수)
  - 보조 지표: 전체 후보를 시드별로 섞어 앞 20개를 뽑았을 때 가장 많은 유형의 개수와 유형 수의 평균·범위
  - 단계: 전 = Nearby만, 후 = Nearby + 검색어 전부. 호출 수와 비용은 추천 1회 기준이다.
- 시드는 측정 전에 정해 두고 결과를 보고 바꾸지 않는다.

## 기록

| 스냅숏 | 내용 |
| --- | --- |
| `2026-12-01-solo` | 혼밥 검색어 섞기 전후. 결과와 해석은 [domains/recommendation.md](../domains/recommendation.md) "혼밥 검색어 섞기 전후 측정" |
