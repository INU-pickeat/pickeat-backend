# Testing

테스트 종류와 네이밍 규칙이다. 실행 방법은 [README.md](../README.md#테스트)를 따른다.

## 종류와 위치

| 종류 | 클래스명 | 위치 | 용도 |
| --- | --- | --- | --- |
| 단위 | `{대상 클래스}Test` | 대상과 같은 패키지 | Entity, Service(저장소는 목), 점수 계산 등 |
| API 계약 | `{도메인}ApiContractTest` | `domain/{도메인}/controller` | 요청 검증, 상태 코드, 응답 형식, 인증 여부 |
| 통합 | `{기능}IntegrationTest` | 스키마·여러 도메인을 검증하면 `com.pickeat.pickeatbackend` 루트, 한 도메인 기능이면 대상 패키지 | 실제 DB로 쿼리·마이그레이션·제약 조건 검증 |

- 통합 테스트는 `@SpringBootTest` + `@Transactional`로 각 테스트를 롤백한다. 로컬 `localhost:5432` PostgreSQL(PostGIS)을 쓰며 CI도 같은 구성이다
- 로컬 DB에 다른 데이터가 있을 수 있으므로 건수는 넣기 전후 차이로 검증하거나, 테스트에서 만든 회원·식당으로 범위를 좁힌다
- 목으로 대체한 Service 테스트는 JPQL·SQL 자체를 검증하지 못한다. 새 쿼리는 통합 테스트를 하나 둔다

## CI의 OpenAPI 하위 호환 검사

PR CI는 대상 브랜치와 PR 병합 후보에서 MockMvc로 OpenAPI 명세를 생성해 oasdiff로 비교한다. 기존 요청에 필수 필드를 추가하는 등 하위 호환성을 깨는 변경이 `ERR`로 보고되면 CI가 실패한다. 로컬에서는 `./gradlew test --tests '*OpenApiExportTest'`로 `build/openapi.json`을 생성할 수 있다.

새 요청 필드가 필요하면 선택 필드로 먼저 배포하고, 프론트가 해당 필드를 보내는 버전을 배포한 뒤 필수로 전환한다. 프론트와 배포 시점을 조율해 의도적으로 계약을 바꾸는 PR에는 `api-breaking` 라벨을 붙인다. 라벨이 붙으면 oasdiff는 변경을 계속 보고하며 `ERR`가 있어도 검사를 통과시킨다. 라벨을 추가하거나 제거하면 CI가 다시 실행된다.

## 메서드 네이밍

- 테스트 메서드명은 영어 camelCase로 동작과 결과를 드러낸다 (`rejectsSecondReviewForPick`)
- 한국어 설명은 `@DisplayName`에 쓴다. 한글 메서드명은 쓰지 않는다

```java
@Test
@DisplayName("Pick 하나에는 후기를 하나만 저장할 수 있다")
void rejectsSecondReviewForPick() {
}
```
