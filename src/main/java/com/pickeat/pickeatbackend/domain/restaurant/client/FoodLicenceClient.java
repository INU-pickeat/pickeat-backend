package com.pickeat.pickeatbackend.domain.restaurant.client;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 공공데이터포털 "행정안전부 식품 일반음식점 조회서비스"(15154916). 매일 갱신, 2일 전 기준이다. 개발계정 하루 3,000건.
 * 인증키가 주소에 들어가므로 이 클라이언트의 예외 메시지는 로그에 남기지 않는다.
 */
@Component
public class FoodLicenceClient {

    private static final String PATH = "https://apis.data.go.kr/1741000/general_restaurants_v2/info_v2";
    private static final int PAGE_SIZE = 100;
    // ponytail: 한 주소·이름에 1,000건까지만 본다(마포구 최대 262건). 넘치는 건물이 로그에 자주 나오면 늘린다.
    private static final int MAX_PAGES = 10;

    private final RestClient restClient;
    private final String serviceKey;

    @Autowired
    public FoodLicenceClient(@Value("${data-go-kr.service-key:}") String serviceKey) {
        this(createBuilder(), serviceKey);
    }

    FoodLicenceClient(RestClient.Builder builder, String serviceKey) {
        this.restClient = builder.build();
        this.serviceKey = serviceKey;
    }

    public boolean configured() {
        return serviceKey != null && !serviceKey.isBlank();
    }

    /** @param districtCode 개방자치단체코드 */
    public List<FoodLicence> findByRoadAddress(String districtCode, String roadAddress) {
        return search(districtCode, "cond[ROAD_NM_ADDR::LIKE]", roadAddress);
    }

    public List<FoodLicence> findByName(String districtCode, String name) {
        return search(districtCode, "cond[BPLC_NM::LIKE]", name);
    }

    private List<FoodLicence> search(String districtCode, String condition, String value) {
        List<FoodLicence> found = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            Body body = fetch(districtCode, condition, value, page);
            found.addAll(body.items().item());
            if (found.size() >= body.totalCount()) {
                return found;
            }
            if (page * PAGE_SIZE >= body.totalCount()) {
                break;
            }
        }
        // 일부만 보고 판단하면 영업 중인 인허가를 놓쳐 폐업으로 잘못 볼 수 있다.
        throw new IllegalStateException("인허가를 다 받지 못했습니다.");
    }

    private Body fetch(String districtCode, String condition, String value, int page) {
        URI uri = URI.create(PATH + "?serviceKey=" + encode(serviceKey) + "&returnType=json"
                + "&pageNo=" + page + "&numOfRows=" + PAGE_SIZE
                + "&" + encode("cond[OPN_ATMY_GRP_CD::EQ]") + "=" + districtCode
                + "&" + encode(condition) + "=" + encode(value));
        Envelope envelope = restClient.get().uri(uri).retrieve().body(Envelope.class);
        // 오류도 HTTP 200으로 올 수 있다. "인허가 없음"으로 잘못 읽지 않도록 결과 코드를 확인한다.
        if (envelope == null || envelope.response() == null || envelope.response().header() == null
                || !"0".equals(envelope.response().header().resultCode())
                || envelope.response().body() == null || envelope.response().body().items() == null
                || envelope.response().body().items().item() == null) {
            throw new IllegalStateException("인허가 조회 응답이 올바르지 않습니다.");
        }
        return envelope.response().body();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static RestClient.Builder createBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requestFactory);
    }

    record Envelope(Response response) {
    }

    record Response(Header header, Body body) {
    }

    record Header(String resultCode) {
    }

    record Body(int totalCount, Items items) {
    }

    record Items(List<FoodLicence> item) {
    }
}
