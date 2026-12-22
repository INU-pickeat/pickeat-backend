package com.pickeat.pickeatbackend.domain.restaurant.service;

import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicence;
import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicenceClient;
import com.pickeat.pickeatbackend.domain.restaurant.dto.LicenceCheckTarget;
import com.pickeat.pickeatbackend.domain.restaurant.entity.DataProvider;
import com.pickeat.pickeatbackend.domain.restaurant.repository.RestaurantRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Google이 모르는 폐업을 인허가 데이터로 찾는다. 같은 주소·이름의 인허가가 모두 폐업이면 의심 목록에만 올린다.
 * 이름·주소 표기가 달라 틀릴 수 있어 추천 제외는 운영자가 확인한 뒤에만 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "licence-closure-check.enabled", havingValue = "true")
public class LicenceClosureCheckJob {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int MAX_CONSECUTIVE_FAILURES = 5;

    private final RestaurantRepository restaurantRepository;
    private final FoodLicenceClient foodLicenceClient;
    private final ClosureCandidateService closureCandidateService;

    @Scheduled(cron = "${licence-closure-check.cron}", zone = "Asia/Seoul")
    public void run() {
        if (!foodLicenceClient.configured()) {
            log.warn("DATA_GO_KR_SERVICE_KEY가 없어 인허가 폐업 점검을 건너뜁니다.");
            return;
        }
        check(LocalDate.now(SEOUL).getDayOfWeek().getValue() - 1);
    }

    void check(int slot) {
        List<LicenceCheckTarget> targets = restaurantRepository.findLicenceCheckTargets(DataProvider.GOOGLE, slot);
        int suspected = 0;
        int unmatched = 0;
        int failed = 0;
        int consecutiveFailures = 0;
        for (LicenceCheckTarget target : targets) {
            try {
                switch (checkOne(target)) {
                    case SUSPECTED -> suspected++;
                    case UNMATCHED -> unmatched++;
                    case OPEN -> { }
                }
                consecutiveFailures = 0;
            } catch (RuntimeException exception) {
                failed++;
                // 예외 메시지에는 인증키가 든 주소가 있을 수 있어 종류만 남긴다.
                log.warn("인허가 확인 실패 restaurantId={} error={}", target.restaurantId(), exception.getClass().getSimpleName());
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("인허가 조회가 {}번 연속 실패해 오늘 점검을 멈춥니다.", consecutiveFailures);
                    break;
                }
            }
        }
        log.info("인허가 폐업 점검 완료 대상={} 의심={} 못맞춤={} 실패={}", targets.size(), suspected, unmatched, failed);
    }

    private Result checkOne(LicenceCheckTarget target) {
        Optional<LicenceMatcher.Address> parsed = LicenceMatcher.parseSeoulAddress(target.address());
        Optional<String> searchKey = LicenceMatcher.searchKey(target.name());
        // 지번 주소로는 API를 검색할 수 없어 이름으로 찾은 뒤 지번을 비교한다.
        if (parsed.isEmpty() || (!parsed.get().road() && searchKey.isEmpty())) {
            closureCandidateService.clear(target.restaurantId());
            return Result.UNMATCHED;
        }
        LicenceMatcher.Address address = parsed.get();
        List<FoodLicence> found = address.road()
                ? foodLicenceClient.findByRoadAddress(address.districtCode(), address.text())
                : foodLicenceClient.findByName(address.districtCode(), searchKey.get());
        List<FoodLicence> matched = found.stream()
                .filter(licence -> LicenceMatcher.sameAddress(address, licence))
                .filter(licence -> LicenceMatcher.sameName(target.name(), licence.name()))
                .toList();
        if (matched.isEmpty() || matched.stream().anyMatch(licence -> !licence.closed())) {
            closureCandidateService.clear(target.restaurantId());
            return matched.isEmpty() ? Result.UNMATCHED : Result.OPEN;
        }

        FoodLicence latest = matched.stream()
                .max(Comparator.comparing(FoodLicence::closedOn, Comparator.nullsFirst(Comparator.naturalOrder())))
                .orElseThrow();
        String openElsewhere = searchKey
                .map(key -> foodLicenceClient.findByName(address.districtCode(), key)).orElse(List.of()).stream()
                .filter(licence -> !licence.closed() && LicenceMatcher.sameName(target.name(), licence.name()))
                .map(FoodLicence::displayAddress)
                .findFirst().orElse(null);
        closureCandidateService.suspect(target.restaurantId(), latest, openElsewhere);
        return Result.SUSPECTED;
    }

    private enum Result {
        OPEN, SUSPECTED, UNMATCHED
    }
}
