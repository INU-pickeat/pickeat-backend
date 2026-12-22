package com.pickeat.pickeatbackend.domain.restaurant.dto;

import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import com.pickeat.pickeatbackend.domain.restaurant.entity.FoodCategory;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.service.RestaurantPhotoService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public record RestaurantResponse(
        Long id,
        String name,
        FoodCategory foodCategory,
        String address,
        Double latitude,
        Double longitude,
        String phoneNumber,
        String openingHoursText,
        BigDecimal externalRating,
        Integer externalRatingCount,
        String priceLevel,
        BigDecimal priceRangeStart,
        BigDecimal priceRangeEnd,
        String priceCurrencyCode,
        String representativeImageUrl,
        Boolean suitableForDate,
        Boolean suitableForFamily,
        Boolean suitableForChildren,
        Boolean suitableForSolo,
        Boolean suitableForGroup,
        Boolean suitableForDogs,
        Boolean parkingAvailable,
        String oneLineReview,
        // 한줄평이 사용자 후기일 때 그 후기 번호. 신고할 때 쓴다. 운영자 한줄평이거나 없으면 null이다.
        Long oneLineReviewId,
        List<String> imageUrls,
        String dataAttribution
) {

    // oneLineReview: 공개 사용자 후기 한줄평 → 탐색 스팟 운영자 한줄평 → ReviewOneLiner.NO_REVIEW 순으로 호출한 쪽이 정해 넘긴다.
    public static RestaurantResponse from(Restaurant restaurant, String oneLineReview, Long oneLineReviewId) {
        return new RestaurantResponse(
                restaurant.getId(),
                restaurant.getName(),
                restaurant.getFoodCategory(),
                restaurant.getAddress(),
                restaurant.getLatitude(),
                restaurant.getLongitude(),
                restaurant.getPhoneNumber(),
                restaurant.getOpeningHoursText(),
                restaurant.getExternalRating(),
                restaurant.getExternalRatingCount(),
                restaurant.getPriceLevel(),
                restaurant.getPriceRangeStart(),
                restaurant.getPriceRangeEnd(),
                restaurant.getPriceCurrencyCode(),
                RestaurantImageUrl.of(restaurant),
                restaurant.getSuitableForDate(),
                restaurant.getSuitableForFamily(),
                restaurant.getSuitableForChildren(),
                restaurant.getSuitableForSolo(),
                restaurant.getSuitableForGroup(),
                restaurant.getSuitableForDogs(),
                restaurant.getParkingAvailable(),
                oneLineReview,
                oneLineReviewId,
                imageUrls(restaurant),
                dataAttribution(restaurant)
        );
    }

    // Google에서 받은 식당 정보(이름·평점·영업시간 등)를 보여줄 때 함께 표시할 출처. 운영자가 직접 넣은 식당은 null.
    public static String dataAttribution(Restaurant restaurant) {
        return restaurant.getDataProvider() == DataProvider.GOOGLE ? RestaurantPhotoAttributionResponse.GOOGLE_MAPS : null;
    }

    // 상세 화면용 이미지 목록(최대 3장). 첫 번째는 representativeImageUrl과 같다. 자체 이미지가 있으면 그것을
    // 먼저 두고 나머지를 Google 사진으로 채운다. Google에 사진이 그만큼 없으면 해당 주소는 404를 응답한다.
    private static List<String> imageUrls(Restaurant restaurant) {
        List<String> urls = new ArrayList<>();
        String own = restaurant.getRepresentativeImageUrl();
        if (own != null && !own.isBlank()) {
            urls.add(own);
        }
        if (restaurant.getId() != null && restaurant.getGooglePlaceId() != null) {
            String photoPath = RestaurantImageUrl.photoPath(restaurant.getId());
            for (int index = 0; urls.size() < RestaurantPhotoService.MAX_PHOTOS; index++) {
                urls.add(index == 0 ? photoPath : photoPath + "?index=" + index);
            }
        }
        return List.copyOf(urls);
    }
}
