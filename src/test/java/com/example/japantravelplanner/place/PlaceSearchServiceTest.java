package com.example.japantravelplanner.place;

import com.example.japantravelplanner.trip.entity.Trip;
import com.example.japantravelplanner.trip.region.City;
import com.example.japantravelplanner.trip.region.Region;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 우리 데이터 장소 찾기의 작은 규칙 (11-29, 7·8단계 C) */
class PlaceSearchServiceTest {

    private static PlaceItem item(String name, String nameKo) {
        return new PlaceItem(PlaceItem.ATTRACTION, PlaceItem.OUR_DATA, 1L, null, name, nameKo, "KYOTO", "교토",
                null, null, null, null, null, null, null, false, null, null, 0, 0);
    }

    @Test
    void 이름이_같은_것_시작하는_것_포함하는_것_순() {
        assertThat(PlaceSearchService.exactness(item("清水寺", "기요미즈데라"), "기요미즈데라")).isZero();
        assertThat(PlaceSearchService.exactness(item("清水寺", "기요미즈데라"), "기요미즈 데라")).isZero();   // 띄어쓰기 무시
        assertThat(PlaceSearchService.exactness(item("清水寺 成就院", "기요미즈데라 조주인"), "기요미즈데라")).isEqualTo(1);
        assertThat(PlaceSearchService.exactness(item("音羽山 清水寺", null), "清水寺")).isEqualTo(2);
    }

    @Test
    void 휴무_요일과_가까운_역을_보기_좋게() {
        assertThat(PlaceSearchService.koreanDays("TUE,WED")).isEqualTo("화요일, 수요일");
        assertThat(PlaceSearchService.koreanDays(null)).isNull();
        assertThat(PlaceSearchService.shortStation("JR日豊本線「別府」駅(東口)から徒歩4分 別府駅から264m")).isEqualTo("別府駅 264m");
        assertThat(PlaceSearchService.shortStation("徒歩5分")).isNull();
    }

    @Test
    void 검색어는_전각_반각과_공백을_맞추고_LIKE_특수_문자는_그대로_찾는다() {
        assertThat(PlaceSearchService.normalize("  ＵＳＪ　 ")).isEqualTo("USJ");
        assertThat(PlaceSearchService.escape("100%_x")).isEqualTo("100\\%\\_x");
    }

    @Test
    void 찾는_범위는_여행_권역의_도시() {
        Trip kansai = Trip.builder().region(Region.KANSAI).baseCity(City.OSAKA).build();
        assertThat(PlaceSearchService.cities(kansai)).contains("OSAKA", "KYOTO", "NARA", "KOBE");
    }

    @Test
    void 카페_장르() {
        assertThat(PlaceSearchService.isCafe("カフェ,喫茶店")).isTrue();
        assertThat(PlaceSearchService.isCafe("ラーメン")).isFalse();
    }

    @Test
    void 자주_쓰는_줄임말과_잘못_쓰는_표기() {
        assertThat(PlaceSearchService.alias("USJ")).isEqualTo("ユニバーサル・スタジオ・ジャパン");
        assertThat(PlaceSearchService.alias("유니버셜 스튜디오")).isEqualTo("유니버설 스튜디오");
        assertThat(PlaceSearchService.alias("usjapan")).isEqualTo("usjapan");   // 영어 줄임말은 통째로 같을 때만
        assertThat(PlaceSearchService.isCafe("카페")).isTrue();                 // 체인 브랜드 장르(한국어)
    }
}
