package com.pickeat.pickeatbackend.domain.restaurant.service;

import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.dto.RestaurantNavigationLinksResponse;
import com.pickeat.pickeatbackend.domain.restaurant.dto.RestaurantResponse;
import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.exception.RestaurantErrorCode;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import com.pickeat.pickeatbackend.domain.review.dto.ReviewOneLiner;
import com.pickeat.pickeatbackend.domain.review.service.ReviewSummaryService;
import com.pickeat.pickeatbackend.global.exception.BusinessException;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class RestaurantService {

    private final RestaurantRepository restaurantRepository;
    private final ReviewSummaryService reviewSummaryService;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public RestaurantResponse getRestaurant(Long restaurantId) {
        Restaurant restaurant = restaurantRepository.findById(restaurantId)
                .orElseThrow(() -> new BusinessException(RestaurantErrorCode.RESTAURANT_NOT_FOUND));
        return RestaurantResponse.from(restaurant, oneLineReview(restaurantId));
    }

    // 상세의 "picker들의 한줄평": 최신 공개 사용자 후기 → 탐색 스팟 운영자 한줄평 → "후기가 없습니다."
    // 탐색 스팟 API의 oneLineIntro와 같은 우선순위다(2026-10-21).
    private String oneLineReview(Long restaurantId) {
        String userReview = reviewSummaryService.getOneLineReviews(List.of(restaurantId)).get(restaurantId);
        if (userReview != null && !userReview.isBlank()) {
            return userReview;
        }
        return restaurantRepository.findCuratedOneLineIntro(restaurantId)
                .filter(intro -> !intro.isBlank())
                .orElse(ReviewOneLiner.NO_REVIEW);
    }

    @Transactional(readOnly = true)
    public RestaurantNavigationLinksResponse getNavigationLinks(Long restaurantId) {
        return restaurantRepository.findById(restaurantId)
                .map(RestaurantNavigationLinksResponse::from)
                .orElseThrow(() -> new BusinessException(RestaurantErrorCode.RESTAURANT_NOT_FOUND));
    }

    @Transactional
    public Restaurant upsertFromGoogle(GooglePlaceResponse place) {
        return upsertFromGoogle(place, null);
    }

    // searchCategories: 검색어로 찾은 식당이면 그 검색어의 카테고리(국밥 → 한식). Google이 일반 유형(restaurant)만 주고
    // 이름 보정 키워드도 없으면 이 카테고리로 저장한다. 없으면 카테고리가 비어 추천 필터를 통과하지 못한다.
    @Transactional
    public Restaurant upsertFromGoogle(GooglePlaceResponse place, FoodCategoryNameOverride.Categories searchCategories) {
        Restaurant restaurant = restaurantRepository.findByGooglePlaceId(place.id())
                .map(existing -> {
                    // 추천의 첫 반경 조회 이후에 운영자가 기록한 제외 상태도 확인한다.
                    entityManager.refresh(existing);
                    return existing;
                })
                .orElseGet(() -> Restaurant.builder()
                        .dataProvider(DataProvider.GOOGLE)
                        .googlePlaceId(place.id())
                        .name(place.displayName().text())
                        .latitude(place.location().latitude())
                        .longitude(place.location().longitude())
                        .build());

        // 이름에 보정 키워드가 있으면 Google 유형보다 그 카테고리를 우선한다(예: 칼국수·장어 → 한식, 양꼬치 → 중식).
        // 없으면 Google 유형을 따르고, Google이 유형을 못 주거나 매핑이 안 되면 기존 분류를 유지한다.
        Optional<FoodCategoryNameOverride.Categories> nameOverride =
                FoodCategoryNameOverride.find(place.displayName().text());
        Optional<FoodCategory> googleCategory = FoodCategory.fromGooglePrimaryType(place.primaryType());
        boolean useSearchCategories = searchCategories != null && nameOverride.isEmpty() && googleCategory.isEmpty();
        FoodCategory foodCategory = useSearchCategories ? searchCategories.primary()
                : nameOverride.map(FoodCategoryNameOverride.Categories::primary)
                        .or(() -> googleCategory)
                        .orElse(restaurant.getFoodCategory());
        BigDecimal rating = place.rating() == null ? null : BigDecimal.valueOf(place.rating());
        GooglePlaceResponse.PriceRange priceRange = place.priceRange();
        BigDecimal priceStart = priceRange == null || priceRange.startPrice() == null
                ? null : priceRange.startPrice().amount();
        BigDecimal priceEnd = priceRange == null || priceRange.endPrice() == null
                ? null : priceRange.endPrice().amount();
        String currencyCode = priceRange == null ? null : firstCurrencyCode(priceRange);

        Boolean suitableForFamily = and(place.goodForChildren(), place.goodForGroups());
        Boolean suitableForChildren = or(place.goodForChildren(), place.menuForChildren());

        restaurant.updateFromGoogle(
                place.displayName().text(),
                foodCategory,
                place.formattedAddress(),
                place.location().latitude(),
                place.location().longitude(),
                rating,
                place.userRatingCount(),
                priceStart,
                priceEnd,
                currencyCode,
                suitableForFamily,
                suitableForChildren,
                place.goodForGroups(),
                place.allowsDogs()
        );
        restaurant.updateSecondaryFoodCategory(
                useSearchCategories ? searchCategories.secondary()
                        : nameOverride.map(FoodCategoryNameOverride.Categories::secondary).orElse(null));
        restaurant.updateOpeningHours(OpeningHours.toWeekMinutes(place.regularOpeningHours()));
        restaurant.updateContactFromGoogle(
                place.nationalPhoneNumber(), OpeningHours.toText(place.regularOpeningHours()));
        restaurant.updateParkingFromGoogle(
                place.parkingOptions() == null ? null : place.parkingOptions().available());

        String previousReason = restaurant.getExcludedReason();
        restaurant.updateGoogleBusinessStatus(place.businessStatus());
        Restaurant saved = restaurantRepository.save(restaurant);
        logExclusionChange(saved, previousReason, place.businessStatus());
        return saved;
    }

    @Transactional
    public void refreshGoogleBusinessStatus(String placeId, String businessStatus) {
        restaurantRepository.findByGooglePlaceId(placeId)
                .filter(restaurant -> restaurant.getDataProvider() == DataProvider.GOOGLE)
                .ifPresent(restaurant -> {
                    String previousReason = restaurant.getExcludedReason();
                    restaurant.updateGoogleBusinessStatus(businessStatus);
                    logExclusionChange(restaurant, previousReason, businessStatus);
                });
    }

    @Transactional
    public void backfillGoogleContact(String placeId, GooglePlaceResponse place) {
        restaurantRepository.findByGooglePlaceId(placeId).ifPresent(restaurant -> {
            GooglePlaceResponse.OpeningHours hours = place.regularOpeningHours();
            restaurant.updateOpeningHours(OpeningHours.toWeekMinutes(hours));
            restaurant.updateContactFromGoogle(place.nationalPhoneNumber(), OpeningHours.toText(hours));
        });
    }

    private void logExclusionChange(Restaurant restaurant, String previousReason, String businessStatus) {
        String newReason = restaurant.getExcludedReason();
        if (!Objects.equals(previousReason, newReason)) {
            log.info("Google 영업 상태 판정 restaurantId={} placeId={} previousReason={} newReason={} businessStatus={}",
                    restaurant.getId(), restaurant.getGooglePlaceId(), previousReason, newReason, businessStatus);
        }
    }

    private String firstCurrencyCode(GooglePlaceResponse.PriceRange priceRange) {
        if (priceRange.startPrice() != null) {
            return priceRange.startPrice().currencyCode();
        }
        return priceRange.endPrice() == null ? null : priceRange.endPrice().currencyCode();
    }

    private Boolean and(Boolean left, Boolean right) {
        if (Boolean.FALSE.equals(left) || Boolean.FALSE.equals(right)) {
            return false;
        }
        return Boolean.TRUE.equals(left) && Boolean.TRUE.equals(right) ? true : null;
    }

    private Boolean or(Boolean left, Boolean right) {
        if (Boolean.TRUE.equals(left) || Boolean.TRUE.equals(right)) {
            return true;
        }
        return Boolean.FALSE.equals(left) && Boolean.FALSE.equals(right) ? false : null;
    }
}
