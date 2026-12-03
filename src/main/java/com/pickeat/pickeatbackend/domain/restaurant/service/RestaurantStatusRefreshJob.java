package com.pickeat.pickeatbackend.domain.restaurant.service;

import static com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant.GOOGLE_CLOSED_PERMANENTLY;
import static com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant.GOOGLE_NOT_FOUND;

import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlacesClient;
import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

@Slf4j
@Component
@ConditionalOnProperty(name = "restaurant-status-refresh.enabled", havingValue = "true")
public class RestaurantStatusRefreshJob {

    private final RestaurantRepository restaurantRepository;
    private final GooglePlacesClient googlePlacesClient;
    private final RestaurantService restaurantService;
    private final int dailyLimit;

    public RestaurantStatusRefreshJob(
            RestaurantRepository restaurantRepository,
            GooglePlacesClient googlePlacesClient,
            RestaurantService restaurantService,
            @Value("${restaurant-status-refresh.daily-limit}") int dailyLimit
    ) {
        this.restaurantRepository = restaurantRepository;
        this.googlePlacesClient = googlePlacesClient;
        this.restaurantService = restaurantService;
        this.dailyLimit = dailyLimit;
    }

    @Scheduled(cron = "${restaurant-status-refresh.cron}", zone = "Asia/Seoul")
    public void run() {
        List<String> targets = restaurantRepository.findGoogleStatusRefreshTargets(
                DataProvider.GOOGLE, List.of(GOOGLE_CLOSED_PERMANENTLY, GOOGLE_NOT_FOUND), Limit.of(dailyLimit));
        for (String placeId : targets) {
            try {
                restaurantService.refreshGoogleBusinessStatus(placeId, fetchStatus(placeId));
            } catch (RuntimeException exception) {
                log.warn("Google 영업 상태 확인 실패 placeId={} error={}", placeId, exception.getClass().getSimpleName());
            }
        }
    }

    private String fetchStatus(String placeId) {
        try {
            return googlePlacesClient.findBusinessStatus(placeId);
        } catch (HttpClientErrorException.NotFound exception) {
            return GOOGLE_NOT_FOUND;
        }
    }
}
