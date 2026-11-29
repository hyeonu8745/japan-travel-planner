package com.example.japantravelplanner.attraction.info;

import com.example.japantravelplanner.attraction.entity.Attraction;
import com.example.japantravelplanner.attraction.entity.NightInfo;
import com.example.japantravelplanner.attraction.entity.OfficialInfo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 관광지 운영 정보 (11-29, 7·8단계 B) */
class VisitInfoTest {

    @Test
    void 공식_정보가_있으면_공식_정보를_그대로() {
        Attraction ninja = Attraction.builder().name("妙立寺(忍者寺)").openingHours("09:00-16:00")
                .officialInfo(OfficialInfo.builder().status("운영").reservation("필수 (전화 예약만 가능, 1개월 전부터)")
                        .hours("09:00~16:00 (종료)").fee("1200엔").closedDays("1월 1일").url("https://myouryuji.or.jp").build())
                .build();

        VisitInfo info = VisitInfo.of(ninja);

        assertThat(info.hours()).isEqualTo("09:00~16:00 (종료)");
        assertThat(info.fee()).isEqualTo("1200엔");
        assertThat(info.closedDays()).isEqualTo("1월 1일");
        assertThat(info.reservationLevel()).isEqualTo(VisitInfo.REQUIRED);
        assertThat(info.url()).isEqualTo("https://myouryuji.or.jp");
    }

    @Test
    void 공식_정보가_없으면_OSM_값을_한국어로() {
        Attraction museum = Attraction.builder().name("미술관").openingHours("Mo off; Tu-Su 09:30-17:00; Dec 28-Jan 04 off")
                .fee("yes").website("https://museum.example").build();

        VisitInfo info = VisitInfo.of(museum);

        assertThat(info.hours()).isEqualTo("월 휴관; 화-일 09:30-17:00; 12월 28-1월 04 휴관");
        assertThat(info.closedDays()).isEqualTo("월요일");
        assertThat(info.fee()).isEqualTo("유료");
        assertThat(info.url()).isEqualTo("https://museum.example");
        assertThat(info.reservationLevel()).isNull();
    }

    @Test
    void 예약_단계() {
        assertThat(VisitInfo.level("권장 (공식 홈페이지 웹 예매)")).isEqualTo(VisitInfo.RECOMMENDED);
        assertThat(VisitInfo.level("평소 불필요, 특별전 예약")).isEqualTo(VisitInfo.SOMETIMES);
        assertThat(VisitInfo.level("불필요 (단, 참관 투어는 홈페이지 사전 예약 필수)")).isEqualTo(VisitInfo.SOMETIMES);
        assertThat(VisitInfo.level("불필요")).isEqualTo(VisitInfo.NONE);
        assertThat(VisitInfo.level(null)).isNull();
    }

    @Test
    void 데이터에_없는_예약_필수_명소는_직접_적은_안내를_쓴다() {
        Attraction ghibli = Attraction.builder().name("三鷹の森ジブリ美術館").openingHours("We-Mo 10:00-18:00; Tu off").build();
        VisitInfo info = VisitInfo.of(ghibli);
        assertThat(info.reservationLevel()).isEqualTo(VisitInfo.REQUIRED);
        assertThat(info.closedDays()).isEqualTo("화요일");
    }

    @Test
    void 야경_명소는_야경_정보도() {
        Attraction tower = Attraction.builder().name("전망대").nightView(true)
                .nightInfo(NightInfo.builder().kind("전망대").hours("~22:00").fee("1,000엔").build()).build();
        assertThat(VisitInfo.of(tower).night().hours()).isEqualTo("~22:00");
    }

    @Test
    void 아무_정보도_없으면_null() {
        assertThat(VisitInfo.of(Attraction.builder().name("작은 신사").build())).isNull();
    }
}
