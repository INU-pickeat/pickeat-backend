package com.pickeat.pickeatbackend.domain.restaurant.entity;

import jakarta.persistence.Column;
import jakarta.persistence.ColumnResult;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityResult;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SqlResultSetMapping;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

@Entity
@DynamicUpdate
@Table(name = "restaurants")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@SqlResultSetMapping(
        name = "Restaurant.withDistance",
        entities = @EntityResult(entityClass = Restaurant.class),
        columns = @ColumnResult(name = "distance_meters", type = Double.class)
)
@NamedNativeQuery(
        name = "Restaurant.findWithinRadius",
        resultSetMapping = "Restaurant.withDistance",
        query = """
                SELECT r.*, ST_Distance(r.location, ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography) AS distance_meters
                FROM restaurants r
                WHERE ST_DWithin(r.location, ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography, :radiusMeters)
                  AND r.excluded_at IS NULL
                ORDER BY distance_meters ASC
                """
)
public class Restaurant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DataProvider dataProvider;

    @Column(unique = true, length = 255)
    private String googlePlaceId;

    @Column(nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private FoodCategory foodCategory;

    // 치킨(한식·주점), 이자카야(일식·주점)처럼 두 카테고리에 걸치는 식당의 두 번째 카테고리. 없으면 null.
    // 추천 후보를 고를 때만 쓰고, 응답의 foodCategory는 항상 첫 번째 카테고리다.
    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private FoodCategory secondaryFoodCategory;

    @Column(length = 500)
    private String address;

    @Column(nullable = false)
    private Double latitude;

    @Column(nullable = false)
    private Double longitude;

    @Column(length = 50)
    private String phoneNumber;

    @Column(columnDefinition = "text")
    private String openingHoursText;

    // Google 정기 영업시간을 [여는 분, 닫는 분] 쌍으로 펼친 값(분 = 요일×1440 + 시×60 + 분, 0=일요일 0시).
    // null이면 영업시간을 모른다. OpeningHours 참고.
    @Column(columnDefinition = "integer[]")
    private int[] openingWeekMinutes;

    @Column(precision = 2, scale = 1)
    private BigDecimal externalRating;

    private Integer externalRatingCount;

    @Column(length = 30)
    private String priceLevel;

    @Column(precision = 19, scale = 2)
    private BigDecimal priceRangeStart;

    @Column(precision = 19, scale = 2)
    private BigDecimal priceRangeEnd;

    @Column(length = 3)
    private String priceCurrencyCode;

    @Column(length = 1000)
    private String representativeImageUrl;

    private Instant externalDataRefreshedAt;

    // Google에서 전화번호·영업시간 텍스트를 받아 온 시각. RestaurantContactBackfillJob 참고.
    private Instant contactFetchedAt;

    private Boolean suitableForDate;
    private Boolean suitableForFamily;
    private Boolean suitableForChildren;
    private Boolean suitableForSolo;
    private Boolean suitableForGroup;
    private Boolean suitableForDogs;

    // Google parkingOptions로 판정한 주차 가능 여부. null이면 모른다. RestaurantService.upsertFromGoogle 참고.
    private Boolean parkingAvailable;

    public static final String GOOGLE_CLOSED_PERMANENTLY = "GOOGLE_CLOSED_PERMANENTLY";
    public static final String GOOGLE_NOT_FOUND = "GOOGLE_NOT_FOUND";

    // 운영자 신고 검토 또는 Google 자동 판정으로 추천 후보에서 뺀 시각과 사유.
    private Instant excludedAt;

    @Column(length = 200)
    private String excludedReason;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Builder
    public Restaurant(
            DataProvider dataProvider,
            String googlePlaceId,
            String name,
            FoodCategory foodCategory,
            String address,
            Double latitude,
            Double longitude,
            BigDecimal externalRating,
            Integer externalRatingCount,
            BigDecimal priceRangeStart,
            BigDecimal priceRangeEnd,
            String priceCurrencyCode,
            Boolean suitableForDate,
            Boolean suitableForFamily,
            Boolean suitableForChildren,
            Boolean suitableForSolo,
            Boolean suitableForGroup,
            Boolean suitableForDogs,
            Boolean parkingAvailable
    ) {
        this.dataProvider = dataProvider == null ? DataProvider.GOOGLE : dataProvider;
        this.googlePlaceId = googlePlaceId;
        this.name = Objects.requireNonNull(name, "식당명은 필수입니다.");
        this.foodCategory = foodCategory;
        this.address = address;
        this.latitude = Objects.requireNonNull(latitude, "위도는 필수입니다.");
        this.longitude = Objects.requireNonNull(longitude, "경도는 필수입니다.");
        this.externalRating = externalRating;
        this.externalRatingCount = externalRatingCount;
        this.priceRangeStart = priceRangeStart;
        this.priceRangeEnd = priceRangeEnd;
        this.priceCurrencyCode = priceCurrencyCode;
        this.suitableForDate = suitableForDate;
        this.suitableForFamily = suitableForFamily;
        this.suitableForChildren = suitableForChildren;
        this.suitableForSolo = suitableForSolo;
        this.suitableForGroup = suitableForGroup;
        this.suitableForDogs = suitableForDogs;
        this.parkingAvailable = parkingAvailable;
    }

    // CURATED 식당은 운영자가 정한 카테고리를 유지한다.
    public void updateSecondaryFoodCategory(FoodCategory secondaryFoodCategory) {
        if (dataProvider == DataProvider.CURATED) {
            return;
        }
        this.secondaryFoodCategory = secondaryFoodCategory == this.foodCategory ? null : secondaryFoodCategory;
    }

    // 요청한 카테고리 중 하나라도 이 식당의 카테고리(보조 포함)와 맞는지.
    public boolean servesAnyOf(Set<FoodCategory> categories) {
        return (foodCategory != null && categories.contains(foodCategory))
                || (secondaryFoodCategory != null && categories.contains(secondaryFoodCategory));
    }

    // CURATED 식당은 운영자가 넣은 이름·카테고리·주소·좌표·평점을 덮어쓰지 않는다. 시드에 없는 가격대는 Google 값을 쓴다.
    // 적합도 필드(suitableFor*)는 내부 편집 값이 우선이라 출처와 관계없이 비어 있을 때만 채운다.
    public void updateFromGoogle(
            String name,
            FoodCategory foodCategory,
            String address,
            Double latitude,
            Double longitude,
            BigDecimal externalRating,
            Integer externalRatingCount,
            BigDecimal priceRangeStart,
            BigDecimal priceRangeEnd,
            String priceCurrencyCode,
            Boolean googleSuitableForFamily,
            Boolean googleSuitableForChildren,
            Boolean googleSuitableForGroup,
            Boolean googleSuitableForDogs
    ) {
        if (dataProvider != DataProvider.CURATED) {
            this.name = Objects.requireNonNull(name, "식당명은 필수입니다.");
            this.foodCategory = foodCategory;
            this.address = address;
            this.latitude = Objects.requireNonNull(latitude, "위도는 필수입니다.");
            this.longitude = Objects.requireNonNull(longitude, "경도는 필수입니다.");
            this.externalRating = externalRating;
            this.externalRatingCount = externalRatingCount;
        }
        this.priceRangeStart = priceRangeStart;
        this.priceRangeEnd = priceRangeEnd;
        this.priceCurrencyCode = priceCurrencyCode;
        if (this.suitableForFamily == null) {
            this.suitableForFamily = googleSuitableForFamily;
        }
        if (this.suitableForChildren == null) {
            this.suitableForChildren = googleSuitableForChildren;
        }
        if (this.suitableForGroup == null) {
            this.suitableForGroup = googleSuitableForGroup;
        }
        if (this.suitableForDogs == null) {
            this.suitableForDogs = googleSuitableForDogs;
        }
        this.externalDataRefreshedAt = Instant.now();
    }

    // 운영자가 확인해 넣은 CURATED 식당은 덮어쓰지 않는다. Google이 값을 주지 않으면 기존 값을 유지한다.
    public void updateContactFromGoogle(String phoneNumber, String openingHoursText) {
        this.contactFetchedAt = Instant.now();
        if (dataProvider == DataProvider.CURATED) {
            return;
        }
        if (phoneNumber != null && !phoneNumber.isBlank()) {
            this.phoneNumber = phoneNumber;
        }
        if (openingHoursText != null && !openingHoursText.isBlank()) {
            this.openingHoursText = openingHoursText;
        }
    }

    // CURATED 식당은 덮어쓰지 않는다. Google이 값을 주지 않으면(null) 기존 값을 유지한다.
    public void updateParkingFromGoogle(Boolean parkingAvailable) {
        if (dataProvider == DataProvider.CURATED || parkingAvailable == null) {
            return;
        }
        this.parkingAvailable = parkingAvailable;
    }

    // 추천의 영업시간 필터용 값이다. 시드에는 없고 Google에서만 받으므로 CURATED 식당도 갱신한다.
    public void updateOpeningHours(int[] openingWeekMinutes) {
        this.openingWeekMinutes = openingWeekMinutes;
    }

    // ponytail: 조회 직후 운영자가 SQL로 제외하면 Google 폐업·영업 재개 갱신이 운영자 제외를 덮거나 풀 수 있다. 현재 규모에서는 허용하고, 문제가 되면 해당 행만 SELECT ... FOR UPDATE로 다시 읽는다.
    public void updateGoogleBusinessStatus(String businessStatus) {
        Instant now = Instant.now();
        externalDataRefreshedAt = now;
        if (excludedByOperator()) {
            return;
        }
        String reason = switch (businessStatus) {
            case null -> excludedReason;
            case "CLOSED_PERMANENTLY" -> GOOGLE_CLOSED_PERMANENTLY;
            // 재확인 작업이 Place Details 404를 앱의 제외 사유로 변환해 전달한다.
            case GOOGLE_NOT_FOUND -> GOOGLE_NOT_FOUND;
            case "OPERATIONAL" -> null;
            default -> excludedReason;
        };
        if (!Objects.equals(excludedReason, reason)) {
            excludedAt = reason == null ? null : now;
            excludedReason = reason;
        }
    }

    // 운영자 판정은 Google 자동 사유보다 우선한다. 이미 운영자가 뺀 식당의 사유는 유지한다.
    public void excludeByOperator(String reason) {
        if (excludedByOperator()) {
            return;
        }
        excludedAt = Instant.now();
        excludedReason = reason;
    }

    private boolean excludedByOperator() {
        return excludedAt != null && !GOOGLE_CLOSED_PERMANENTLY.equals(excludedReason)
                && !GOOGLE_NOT_FOUND.equals(excludedReason);
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
