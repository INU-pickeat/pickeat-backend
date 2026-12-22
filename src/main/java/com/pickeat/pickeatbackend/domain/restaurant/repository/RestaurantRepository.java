package com.pickeat.pickeatbackend.domain.restaurant.repository;

import com.pickeat.pickeatbackend.domain.restaurant.dto.LicenceCheckTarget;
import com.pickeat.pickeatbackend.domain.restaurant.entity.Restaurant;
import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RestaurantRepository extends JpaRepository<Restaurant, Long>, RestaurantRepositoryCustom {

    Optional<Restaurant> findByGooglePlaceId(String googlePlaceId);

    @Query("""
            SELECT r.googlePlaceId FROM Restaurant r
            WHERE r.dataProvider = :provider AND r.googlePlaceId IS NOT NULL AND r.googlePlaceId <> ''
              AND (r.excludedAt IS NULL OR r.excludedReason IN :automaticReasons)
            ORDER BY r.externalDataRefreshedAt ASC NULLS FIRST, r.id ASC
            """)
    List<String> findGoogleStatusRefreshTargets(
            @Param("provider") DataProvider provider, @Param("automaticReasons") List<String> automaticReasons, Limit limit);

    // 서울 식당을 id로 7등분해 하루에 한 묶음씩, 일주일에 한 번 확인한다. 진행 상태를 따로 저장하지 않는다.
    @Query("""
            SELECT new com.pickeat.pickeatbackend.domain.restaurant.dto.LicenceCheckTarget(r.id, r.name, r.address)
            FROM Restaurant r
            WHERE r.dataProvider = :provider AND r.excludedAt IS NULL
              AND r.address LIKE '%서울%' AND MOD(r.id, 7) = :slot
            ORDER BY r.id ASC
            """)
    List<LicenceCheckTarget> findLicenceCheckTargets(@Param("provider") DataProvider provider, @Param("slot") int slot);

    List<Restaurant> findByDataProviderAndContactFetchedAtIsNullOrderByIdAsc(DataProvider dataProvider, Limit limit);

    // 탐색 스팟 식당이면 운영자 한줄평(discovery_spot_restaurants.one_line_intro), 아니면 빈 값.
    @Query(value = """
            SELECT dsr.one_line_intro FROM discovery_spot_restaurants dsr
            WHERE dsr.restaurant_id = :restaurantId
            ORDER BY dsr.id
            LIMIT 1
            """, nativeQuery = true)
    Optional<String> findCuratedOneLineIntro(@Param("restaurantId") Long restaurantId);
}
