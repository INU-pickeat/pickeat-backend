package com.pickeat.pickeatbackend.domain.restaurant.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDate;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class FoodLicenceClientTest {

    private MockRestServiceServer server;
    private FoodLicenceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new FoodLicenceClient(builder, "test+key");
    }

    @Test
    @DisplayName("구 코드와 도로명을 인코딩해 보내고 다음 쪽까지 모두 읽는다")
    void readsEveryPage() {
        server.expect(requestTo(Matchers.allOf(
                        Matchers.startsWith("https://apis.data.go.kr/1741000/general_restaurants_v2/info_v2?serviceKey=test%2Bkey&"),
                        Matchers.containsString("&pageNo=1&"),
                        Matchers.containsString("&cond%5BOPN_ATMY_GRP_CD%3A%3AEQ%5D=3130000&"),
                        Matchers.containsString("&cond%5BROAD_NM_ADDR%3A%3ALIKE%5D=%ED%99%8D%EC%9D%B5%EB%A1%9C+1"))))
                .andRespond(withSuccess(body(101, "A", "03", "2026-12-16"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(Matchers.containsString("&pageNo=2&")))
                .andRespond(withSuccess(body(101, "B", "01", ""), MediaType.APPLICATION_JSON));

        List<FoodLicence> found = client.findByRoadAddress("3130000", "홍익로 1");

        assertThat(found).extracting(FoodLicence::licenceNo).containsExactly("A", "B");
        assertThat(found.getFirst().closed()).isTrue();
        assertThat(found.getFirst().closedOn()).isEqualTo(LocalDate.of(2026, 12, 16));
        assertThat(found.getLast().closed()).isFalse();
        assertThat(found.getLast().closedOn()).isNull();
        server.verify();
    }

    @Test
    @DisplayName("HTTP 200으로 온 오류를 인허가 없음으로 읽지 않는다")
    void rejectsErrorResultCode() {
        server.expect(requestTo(Matchers.anything())).andRespond(withSuccess(
                "{\"response\":{\"header\":{\"resultCode\":\"22\",\"resultMsg\":\"LIMIT\"}}}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.findByName("3130000", "화설")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("다 읽지 못할 만큼 많으면 일부만 돌려주지 않고 실패한다")
    void rejectsTruncatedResult() {
        server.expect(ExpectedCount.times(10), requestTo(Matchers.anything()))
                .andRespond(withSuccess(body(1001, "A", "03", ""), MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.findByName("3130000", "식당")).isInstanceOf(IllegalStateException.class);
    }

    private static String body(int total, String licenceNo, String status, String closedOn) {
        return """
                {"response":{"header":{"resultCode":"0","resultMsg":"OK"},"body":{"totalCount":%d,"items":{"item":[
                {"MNG_NO":"%s","BPLC_NM":"식당","ROAD_NM_ADDR":"","LOTNO_ADDR":"서울특별시 마포구 서교동 1",
                 "SALS_STTS_CD":"%s","CLSBIZ_YMD":"%s","LCPMT_YMD":"2020-01-01"}]}}}}
                """.formatted(total, licenceNo, status, closedOn);
    }
}
