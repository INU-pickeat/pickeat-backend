package com.pickeat.pickeatbackend.measure;

import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlaceResponse;
import com.pickeat.pickeatbackend.domain.restaurant.client.GooglePlacesClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import tools.jackson.databind.json.JsonMapper;

// 추천 후보 측정 하네스. 사용법과 지표 정의는 docs/measurements/README.md.
// 재현 모드(기본): 저장된 스냅숏만 읽어 집계한다. Google 호출 0번.
// 실제 호출 모드(live=true): 예상 호출 수·비용을 먼저 출력하고 한도를 넘으면 멈춘다. 결과는 새 스냅숏으로 저장한다.
// 스냅숏에는 Google 약관상 저장할 수 있는 place_id와 집계에 필요한 primaryType·반경 안 여부만 남긴다.
public final class CandidateMeasurement {

    static final Path BASE = Path.of("docs/measurements");
    static final Path CONFIG = BASE.resolve("candidates.json");
    static final Path SNAPSHOTS = BASE.resolve("snapshots");
    static final String NEARBY = "nearby";
    static final String TEXT = "text:";

    record Config(int radiusMeters, int maxCalls, double usdPerCall, int sampleSize, List<Long> seeds,
                  Map<String, Region> regions, Map<String, Companion> companions) {
    }

    record Region(String name, double latitude, double longitude) {
    }

    record Companion(List<String> types, List<String> keywords) {
    }

    record Place(String id, String primaryType, boolean inRadius) {
    }

    record Call(String request, List<Place> places) {
    }

    record Snapshot(String measuredAt, String region, String regionName, double latitude, double longitude,
                    int radiusMeters, String companion, List<String> types, List<String> keywords, List<Call> calls) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public static void main(String[] args) throws IOException {
        Map<String, String> opt = new HashMap<>();
        for (String arg : args) {
            String[] kv = arg.split("=", 2);
            opt.put(kv[0], kv.length > 1 ? kv[1] : "");
        }
        Config config = JSON.readValue(CONFIG.toFile(), Config.class);
        String companion = opt.getOrDefault("companion", "solo");
        if (!config.companions().containsKey(companion)) {
            throw new IllegalArgumentException("설정에 없는 동행: " + companion + " (" + config.companions().keySet() + ")");
        }
        String regionArg = opt.getOrDefault("region", "all");
        List<String> regions = regionArg.equals("all") ? List.copyOf(config.regions().keySet()) : List.of(regionArg.split(","));
        regions.forEach(r -> {
            if (!config.regions().containsKey(r)) {
                throw new IllegalArgumentException("설정에 없는 지역: " + r + " (" + config.regions().keySet() + ")");
            }
        });

        List<Snapshot> snapshots = Boolean.parseBoolean(opt.get("live"))
                ? live(config, regions, companion, opt)
                : replay(regions, companion, opt.getOrDefault("snapshot", ""));
        String report = report(config, snapshots);
        System.out.println(report);
    }

    private static List<Snapshot> live(Config config, List<String> regions, String companion, Map<String, String> opt)
            throws IOException {
        Companion c = config.companions().get(companion);
        int perRegion = 1 + c.keywords().size();
        int calls = regions.size() * perRegion;
        int limit = opt.getOrDefault("maxCalls", "").isBlank() ? config.maxCalls() : Integer.parseInt(opt.get("maxCalls"));
        System.out.printf("실제 호출 예정: %d번 (지역 %d × (Nearby 1 + 검색어 %d)), 예상 비용 $%.2f, 한도 %d번%n",
                calls, regions.size(), c.keywords().size(), calls * config.usdPerCall(), limit);
        if (calls > limit) {
            throw new IllegalStateException("예상 호출 수가 한도를 넘어 멈춘다. 지역을 줄이거나 -PmaxCalls로 한도를 올린다.");
        }
        String today = LocalDate.now(ZoneId.of("Asia/Seoul")).toString();
        String name = opt.getOrDefault("snapshot", "").isBlank() ? today + "-" + companion : opt.get("snapshot");
        Path dir = SNAPSHOTS.resolve(name);
        for (String region : regions) {
            if (Files.exists(dir.resolve(region + "-" + companion + ".json"))) {
                throw new IllegalStateException("이미 있는 스냅숏은 덮어쓰지 않는다: " + dir + " (-Psnapshot으로 새 이름)");
            }
        }
        String key = Files.readString(Path.of(opt.getOrDefault("keyFile", ".local/google-key"))).strip();
        GooglePlacesClient client = new GooglePlacesClient(key, new SimpleMeterRegistry());
        Files.createDirectories(dir);

        List<Snapshot> result = new ArrayList<>();
        for (String regionKey : regions) {
            Region region = config.regions().get(regionKey);
            List<Call> regionCalls = new ArrayList<>();
            regionCalls.add(new Call(NEARBY, trim(region, config.radiusMeters(), client.findNearbyRestaurants(
                    region.latitude(), region.longitude(), config.radiusMeters(),
                    GooglePlacesClient.RankPreference.POPULARITY, new LinkedHashSet<>(c.types())))));
            for (String keyword : c.keywords()) {
                regionCalls.add(new Call(TEXT + keyword, trim(region, config.radiusMeters(),
                        client.searchText(region.latitude(), region.longitude(), config.radiusMeters(), keyword))));
            }
            Snapshot snapshot = new Snapshot(today, regionKey, region.name(), region.latitude(), region.longitude(),
                    config.radiusMeters(), companion, c.types(), c.keywords(), regionCalls);
            JSON.writerWithDefaultPrettyPrinter().writeValue(dir.resolve(regionKey + "-" + companion + ".json").toFile(), snapshot);
            result.add(snapshot);
        }
        System.out.println("저장: " + dir);
        return result;
    }

    private static List<Snapshot> replay(List<String> regions, String companion, String name) throws IOException {
        Path dir;
        if (name.isBlank()) {
            try (Stream<Path> dirs = Files.list(SNAPSHOTS)) {
                dir = dirs.filter(Files::isDirectory).max(Path::compareTo)
                        .orElseThrow(() -> new IllegalStateException("스냅숏이 없다: " + SNAPSHOTS));
            }
        } else {
            dir = SNAPSHOTS.resolve(name);
        }
        System.out.println("재현 모드: " + dir + " (Google 호출 0번)");
        List<Snapshot> result = new ArrayList<>();
        for (String region : regions) {
            result.add(JSON.readValue(dir.resolve(region + "-" + companion + ".json").toFile(), Snapshot.class));
        }
        return result;
    }

    private static List<Place> trim(Region region, int radius, List<GooglePlaceResponse> places) {
        return places.stream().map(p -> new Place(p.id(), p.primaryType(), p.location() != null
                && distance(region.latitude(), region.longitude(), p.location().latitude(), p.location().longitude()) <= radius))
                .toList();
    }

    static String report(Config config, List<Snapshot> snapshots) {
        StringBuilder main = new StringBuilder();
        StringBuilder sample = new StringBuilder();
        StringBuilder raw = new StringBuilder();
        int measuredCalls = 0;
        for (Snapshot s : snapshots) {
            measuredCalls += s.calls().size();
            List<Call> before = s.calls().stream().filter(c -> c.request().equals(NEARBY)).toList();
            for (List<Call> phase : List.of(before, s.calls())) {
                String label = phase == before ? "전" : "후";
                List<Place> pool = unique(phase);
                Map<String, Long> dist = types(pool);
                long top = dist.values().stream().findFirst().orElse(0L);
                String topNames = dist.entrySet().stream().filter(e -> e.getValue() == top).map(Map.Entry::getKey)
                        .collect(Collectors.joining(" · "));
                main.append(String.format("| %s | %s | %d번 ($%.2f) | %d | %s %d (%.0f%%) | %d | %d |%n",
                        s.regionName(), label, phase.size(), phase.size() * config.usdPerCall(), pool.size(),
                        topNames, top, pool.isEmpty() ? 0 : 100.0 * top / pool.size(), dist.size(),
                        pool.stream().filter(p -> !p.inRadius()).count()));

                List<Long> tops = new ArrayList<>();
                List<Integer> kinds = new ArrayList<>();
                for (long seed : config.seeds()) {
                    List<Place> shuffled = new ArrayList<>(pool);
                    Collections.shuffle(shuffled, new Random(seed));
                    Map<String, Long> picked = types(shuffled.subList(0, Math.min(config.sampleSize(), shuffled.size())));
                    tops.add(picked.values().stream().findFirst().orElse(0L));
                    kinds.add(picked.size());
                }
                sample.append(String.format("| %s | %s | %.1f (%d~%d) | %.1f (%d~%d) |%n", s.regionName(), label,
                        tops.stream().mapToLong(Long::longValue).average().orElse(0), Collections.min(tops), Collections.max(tops),
                        kinds.stream().mapToInt(Integer::intValue).average().orElse(0), Collections.min(kinds), Collections.max(kinds)));
            }
            for (Call call : s.calls()) {
                raw.append("- ").append(s.regionName()).append(' ').append(call.request()).append(": ")
                        .append(format(types(call.places()))).append('\n');
            }
        }
        Snapshot first = snapshots.getFirst();
        return "측정 " + first.measuredAt() + ", 동행 " + first.companion() + ", 반경 " + first.radiusMeters()
                + "m, 유형 " + first.types() + ", 검색어 " + first.keywords() + ", 시드 " + config.seeds()
                + ", 측정 호출 " + measuredCalls + "번\n\n"
                + "전체 후보(중복 제거) 유형 분포 — 호출 수는 추천 1회당(전: Nearby 1번, 후: Nearby + 검색어 전부)\n\n"
                + "| 지역 | 단계 | 호출(비용) | 후보 | 가장 많은 유형 | 유형 수 | 반경 밖 |\n"
                + "| --- | --- | --- | --- | --- | --- | --- |\n" + main
                + "\n무작위 " + config.sampleSize() + "개 추출(시드 " + config.seeds() + ")\n\n"
                + "| 지역 | 단계 | 가장 많은 유형의 개수 평균 (범위) | 유형 수 평균 (범위) |\n"
                + "| --- | --- | --- | --- |\n" + sample
                + "\n호출별 유형 목록\n\n" + raw;
    }

    private static List<Place> unique(List<Call> calls) {
        Map<String, Place> unique = new LinkedHashMap<>();
        calls.forEach(c -> c.places().forEach(p -> unique.putIfAbsent(p.id(), p)));
        return List.copyOf(unique.values());
    }

    // 개수 내림차순, 같으면 이름순.
    static Map<String, Long> types(List<Place> places) {
        return places.stream()
                .collect(Collectors.groupingBy(p -> p.primaryType() == null ? "(none)" : p.primaryType(), Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    private static String format(Map<String, Long> dist) {
        return dist.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", "));
    }

    private static double distance(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6_371_000 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private CandidateMeasurement() {
    }
}
