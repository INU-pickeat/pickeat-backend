package com.pickeat.pickeatbackend.domain.restaurant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlacesClient;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

@SpringBootTest
@Transactional
class RestaurantStatusRefreshJobIntegrationTest {

    @Autowired RestaurantRepository restaurantRepository;
    @Autowired RestaurantService restaurantService;
    @Autowired JdbcTemplate jdbcTemplate;
    @MockitoBean GooglePlacesClient googlePlacesClient;

    @Test
    @DisplayName("404는 제외하고 확인 시각을 갱신하며 통신 실패는 다음 차례에 남긴다")
    void excludesNotFoundAndLeavesFailedRequestsForRetry() {
        jdbcTemplate.update("""
                INSERT INTO restaurants (name, google_place_id, latitude, longitude)
                VALUES ('삭제된 식당', 'refresh-missing', 0, 0), ('응답 오류 식당', 'refresh-error', 0, 0)
                """);
        when(googlePlacesClient.findBusinessStatus("refresh-missing")).thenThrow(HttpClientErrorException.create(
                HttpStatus.NOT_FOUND, "Not Found", HttpHeaders.EMPTY, new byte[0], null));
        when(googlePlacesClient.findBusinessStatus("refresh-error")).thenThrow(new RestClientException("timeout"));

        RestaurantStatusRefreshJob job = new RestaurantStatusRefreshJob(
                restaurantRepository, googlePlacesClient, restaurantService, 2);
        job.run();
        restaurantRepository.flush();

        Restaurant missing = restaurantRepository.findByGooglePlaceId("refresh-missing").orElseThrow();
        Restaurant failed = restaurantRepository.findByGooglePlaceId("refresh-error").orElseThrow();
        assertThat(missing.getExcludedAt()).isNotNull();
        assertThat(missing.getExcludedReason()).isEqualTo(Restaurant.GOOGLE_NOT_FOUND);
        assertThat(missing.getExternalDataRefreshedAt()).isNotNull();
        assertThat(failed.getExcludedAt()).isNull();
        assertThat(failed.getExternalDataRefreshedAt()).isNull();

        Instant checkedAt = missing.getExternalDataRefreshedAt();
        restaurantService.refreshGoogleBusinessStatus("refresh-missing", "OPERATIONAL");
        restaurantRepository.flush();
        assertThat(missing.getExcludedAt()).isNull();
        assertThat(missing.getExcludedReason()).isNull();
        assertThat(missing.getExternalDataRefreshedAt()).isAfter(checkedAt);
    }
}
