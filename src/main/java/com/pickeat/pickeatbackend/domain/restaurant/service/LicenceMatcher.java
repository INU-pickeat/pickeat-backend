package com.pickeat.pickeatbackend.domain.restaurant.service;

import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicence;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Google 식당과 인허가를 이름·주소로 맞춘다. 표기가 서로 달라 틀릴 수 있으므로 결과는 "의심"으로만 쓴다. */
final class LicenceMatcher {

    // 개방자치단체코드. 2026-12-22 API로 25개 구를 모두 확인했다.
    private static final Map<String, String> SEOUL_DISTRICTS = Map.ofEntries(
            Map.entry("종로구", "3000000"), Map.entry("중구", "3010000"), Map.entry("용산구", "3020000"),
            Map.entry("성동구", "3030000"), Map.entry("광진구", "3040000"), Map.entry("동대문구", "3050000"),
            Map.entry("중랑구", "3060000"), Map.entry("성북구", "3070000"), Map.entry("강북구", "3080000"),
            Map.entry("도봉구", "3090000"), Map.entry("노원구", "3100000"), Map.entry("은평구", "3110000"),
            Map.entry("서대문구", "3120000"), Map.entry("마포구", "3130000"), Map.entry("양천구", "3140000"),
            Map.entry("강서구", "3150000"), Map.entry("구로구", "3160000"), Map.entry("금천구", "3170000"),
            Map.entry("영등포구", "3180000"), Map.entry("동작구", "3190000"), Map.entry("관악구", "3200000"),
            Map.entry("서초구", "3210000"), Map.entry("강남구", "3220000"), Map.entry("송파구", "3230000"),
            Map.entry("강동구", "3240000"));

    private static final Pattern DISTRICT = Pattern.compile("(?<!\\S)([가-힣]+구)(?!\\S)");
    // "와우산로21길 19-12". "성미산로 29길"의 29나 "을지로3가"의 3처럼 이름의 일부인 숫자는 건물 번호로 보지 않는다.
    private static final Pattern ROAD =
            Pattern.compile("([가-힣][가-힣0-9]*(?:로|길))\\s*(\\d+(?:-\\d+)?)(?![\\d길가-])");
    // "서교동 407-12", "을지로3가 12". 호·층 앞의 숫자는 번지가 아니다.
    private static final Pattern LOT =
            Pattern.compile("([가-힣]+(?:\\d*동|\\d+가))\\s*(\\d+(?:-\\d+)?)(?![\\d호층-])");
    private static final int SEARCH_KEY_LENGTH = 3;

    private LicenceMatcher() {
    }

    record Address(String districtCode, String street, String number, boolean road) {

        String text() {
            return street + " " + number;
        }
    }

    static Optional<Address> parseSeoulAddress(String address) {
        if (address == null || !address.contains("서울")) {
            return Optional.empty();
        }
        String code = DISTRICT.matcher(address).results()
                .map(result -> SEOUL_DISTRICTS.get(result.group(1)))
                .filter(found -> found != null)
                .findFirst().orElse(null);
        if (code == null) {
            return Optional.empty();
        }
        return find(ROAD, address, code, true).or(() -> find(LOT, address, code, false));
    }

    private static Optional<Address> find(Pattern pattern, String text, String code, boolean road) {
        // Google은 "성미산로 29길"처럼 띄어 쓰기도 한다. 인허가는 "성미산로29길"이다.
        Matcher matcher = pattern.matcher(text.replaceAll("로\\s+(\\d+길)", "로$1"));
        return matcher.find()
                ? Optional.of(new Address(code, matcher.group(1), matcher.group(2), road))
                : Optional.empty();
    }

    static boolean sameAddress(Address address, FoodLicence licence) {
        String text = address.road() ? licence.roadAddress() : licence.lotAddress();
        return text != null && find(address.road() ? ROAD : LOT, text, address.districtCode(), address.road())
                .filter(address::equals).isPresent();
    }

    // 한쪽이 다른 쪽을 포함해도 같은 이름으로 본다("하이디라오" ⊂ "하이디라오코리아"). 두 글자는 우연히 겹치기 쉬워 완전히 같을 때만 인정한다.
    static boolean sameName(String restaurantName, String licenceName) {
        for (String left : variants(restaurantName)) {
            for (String right : variants(licenceName)) {
                String shorter = left.length() <= right.length() ? left : right;
                String longer = shorter.equals(left) ? right : left;
                if (left.equals(right) || (shorter.length() >= 3 && longer.contains(shorter))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 이름 검색에 쓸 앞 글자. 한글 이름이 없으면 빈 값. */
    static Optional<String> searchKey(String name) {
        for (String part : split(name)) {
            String korean = withoutBranch(part).replaceAll("[^가-힣]", "");
            if (korean.length() >= 2) {
                return Optional.of(korean.substring(0, Math.min(SEARCH_KEY_LENGTH, korean.length())));
            }
        }
        return Optional.empty();
    }

    // Google 이름은 "한글 | English | 日本語 | 지점"처럼 여러 표기가 섞여 온다.
    private static Set<String> variants(String name) {
        Set<String> variants = new HashSet<>();
        String[] parts = split(name);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].strip();
            // "돈수백 | 홍대점"의 "홍대점"처럼 지점명만 있는 조각은 다른 식당과도 겹친다.
            if (i > 0 && part.endsWith("점") && !part.contains(" ")) {
                continue;
            }
            String base = withoutBranch(part);
            variants.add(normalize(part));
            variants.add(normalize(base));
            variants.add(base.replaceAll("[^가-힣]", ""));
        }
        variants.removeIf(variant -> variant.length() < 2);
        return variants;
    }

    private static String[] split(String name) {
        return name == null ? new String[0] : name.split("[|/()\\[\\],]");
    }

    // "돈수백 홍대직영점" → "돈수백". "홍대점 홍콩반점"처럼 떼고 남은 말도 지점이면 그대로 둔다.
    private static String withoutBranch(String part) {
        String trimmed = part.strip();
        int lastSpace = trimmed.lastIndexOf(' ');
        if (lastSpace < 0 || !trimmed.endsWith("점")) {
            return trimmed;
        }
        String base = trimmed.substring(0, lastSpace).strip();
        return base.endsWith("점") ? trimmed : base;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^0-9a-z가-힣]", "");
    }
}
