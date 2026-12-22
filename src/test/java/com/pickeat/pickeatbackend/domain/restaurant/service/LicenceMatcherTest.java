package com.pickeat.pickeatbackend.domain.restaurant.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pickeat.pickeatbackend.domain.restaurant.client.FoodLicence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LicenceMatcherTest {

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "대한민국 서울특별시 마포구 와우산로21길 19-12 1층; 3130000; 와우산로21길; 19-12; true",
            "서울 강남구 논현로163길 13-5 한가빌딩 1층; 3220000; 논현로163길; 13-5; true",
            "대한민국 서울특별시 마포구 성미산로 29길 11; 3130000; 성미산로29길; 11; true",
            "연남동 240-64번지 지층 마포구 서울특별시 KR; 3130000; 연남동; 240-64; false",
            "서울특별시 중구 을지로3가 12-3; 3010000; 을지로3가; 12-3; false",
    })
    @DisplayName("서울 주소에서 구 코드와 도로명 또는 지번을 뽑는다")
    void parsesSeoulAddress(String text, String code, String street, String number, boolean road) {
        assertThat(LicenceMatcher.parseSeoulAddress(text))
                .contains(new LicenceMatcher.Address(code, street, number, road));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "대한민국 부산광역시 중구 광복로 12", "대한민국 서울특별시 마포구", "대한민국 서울특별시 마포구 서교동 2층"
    })
    @DisplayName("서울이 아니거나 번호가 없는 주소는 확인하지 않는다")
    void skipsUnusableAddress(String text) {
        assertThat(LicenceMatcher.parseSeoulAddress(text)).isEmpty();
    }

    @Test
    @DisplayName("건물 번호가 앞부분만 같은 인허가는 같은 주소가 아니다")
    void rejectsPrefixBuildingNumber() {
        LicenceMatcher.Address address = LicenceMatcher.parseSeoulAddress("서울특별시 마포구 홍익로 1").orElseThrow();

        assertThat(LicenceMatcher.sameAddress(address, licence("서울특별시 마포구 홍익로 1, 1층 (서교동)"))).isTrue();
        assertThat(LicenceMatcher.sameAddress(address, licence("서울특별시 마포구 홍익로 10, 1층 (서교동)"))).isFalse();
        assertThat(LicenceMatcher.sameAddress(address, licence("서울특별시 마포구 홍익로 1-1 (서교동)"))).isFalse();
        assertThat(LicenceMatcher.sameAddress(address, licence(null))).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "홍콩식당 홍대점; 홍콩식당홍대; true",
            "하이디라오 홍대지점; 하이디라오코리아(주) 홍대지점; true",
            "Hwaseol | 화설 | 연남; 화설; true",
            "화설; 화설 연남본점; true",
            "이대조뼈다귀; 이대조 뼈다귀 홍대점; true",
            "화설; 화설당; false",
            "홍대점 홍콩반점; 돈수백 홍대점; false",
            "돈수백 | 홍대점; 돈카츠 홍대점; false",
            "돈수백 홍대직영점; 돈카츠 홍대직영점; false",
    })
    @DisplayName("지점 이름과 여러 언어 표기를 걷어 내고 이름을 비교하며 두 글자 이름은 완전히 같아야 한다")
    void comparesNames(String restaurantName, String licenceName, boolean same) {
        assertThat(LicenceMatcher.sameName(restaurantName, licenceName)).isEqualTo(same);
    }

    private static FoodLicence licence(String roadAddress) {
        return new FoodLicence("1", "식당", roadAddress, null, "01", "");
    }
}
