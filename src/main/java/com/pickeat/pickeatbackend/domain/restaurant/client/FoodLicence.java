package com.pickeat.pickeatbackend.domain.restaurant.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;

/** 행정안전부 일반음식점 인허가 한 건. */
public record FoodLicence(
        @JsonProperty("MNG_NO") String licenceNo,
        @JsonProperty("BPLC_NM") String name,
        @JsonProperty("ROAD_NM_ADDR") String roadAddress,
        @JsonProperty("LOTNO_ADDR") String lotAddress,
        @JsonProperty("SALS_STTS_CD") String statusCode,
        @JsonProperty("CLSBIZ_YMD") String closedDate
) {

    private static final String CLOSED = "03";

    public boolean closed() {
        return CLOSED.equals(statusCode);
    }

    public LocalDate closedOn() {
        return closedDate == null || closedDate.isBlank() ? null : LocalDate.parse(closedDate);
    }

    public String displayAddress() {
        return roadAddress == null || roadAddress.isBlank() ? lotAddress : roadAddress;
    }
}
