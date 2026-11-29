package com.example.japantravelplanner.place;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 구글 지도 링크 읽기·짧은 링크 따라가기 (11-29, 7·8단계 C) */
class MapsLinkTest {

    @Test
    void 장소_주소에서_이름과_장소_표시_좌표를_읽는다() {
        URI uri = URI.create("https://www.google.com/maps/place/%E6%B8%85%E6%B0%B4%E5%AF%BA/@34.9949,135.7804,17z/"
                + "data=!3m1!4b1!4m6!3m5!1s0x600108d0a2b0b4b5:0x3a6f0d1b2c3d4e5f!8m2!3d34.9948561!4d135.7850463!16zL20vMDFtZ3Ri");
        MapsLink link = MapsLink.parse(uri).orElseThrow();
        assertThat(link.name()).isEqualTo("清水寺");
        assertThat(link.lat()).isEqualTo(34.9948561);   // 지도 가운데(@)가 아니라 장소 표시(!3d!4d)
        assertThat(link.lng()).isEqualTo(135.7850463);
        assertThat(link.placeId()).isNull();
        assertThat(link.directions()).isFalse();
    }

    @Test
    void 장소_id_가_있는_주소() {
        MapsLink a = MapsLink.parse(URI.create("https://www.google.com/maps/search/?api=1&query=%E6%B8%85%E6%B0%B4%E5%AF%BA"
                + "&query_place_id=ChIJB_vchdMIAWARujTEUIZlr2I")).orElseThrow();
        assertThat(a.placeId()).isEqualTo("ChIJB_vchdMIAWARujTEUIZlr2I");
        assertThat(a.name()).isEqualTo("清水寺");
        MapsLink b = MapsLink.parse(URI.create("https://maps.google.com/?q=place_id:ChIJB_vchdMIAWARujTEUIZlr2I")).orElseThrow();
        assertThat(b.placeId()).isEqualTo("ChIJB_vchdMIAWARujTEUIZlr2I");
    }

    @Test
    void 길찾기_주소와_좌표만_있는_주소() {
        assertThat(MapsLink.parse(URI.create("https://www.google.com/maps/dir/%E4%BA%AC%E9%83%BD%E9%A7%85/%E6%B8%85%E6%B0%B4%E5%AF%BA/"
                + "@34.99,135.77,14z")).orElseThrow().directions()).isTrue();
        MapsLink pin = MapsLink.parse(URI.create("https://www.google.com/maps?q=34.9948,135.7850")).orElseThrow();
        assertThat(pin.name()).isNull();
        assertThat(pin.lat()).isEqualTo(34.9948);
    }

    @Test
    void 구글_지도가_아닌_주소는_읽지_않는다() {
        assertThat(MapsLink.parse(URI.create("https://example.com/maps/place/x"))).isEmpty();
        assertThat(MapsLink.parse(URI.create("https://www.google.com/search?q=x"))).isEmpty();
    }

    @Test
    void 짧은_링크는_허용한_곳으로만_따라간다() {
        MapsLinkResolver resolver = new MapsLinkResolver(uri -> uri.getHost().equals("maps.app.goo.gl")
                ? Optional.of("https://www.google.com/maps/place/%E9%87%91%E9%96%A3%E5%AF%BA/data=!3d35.0394!4d135.7292")
                : Optional.empty());
        MapsLink link = resolver.resolve("金閣寺 https://maps.app.goo.gl/AbCdEf123");   // 공유하면 이름이 앞에 붙는다
        assertThat(link.name()).isEqualTo("金閣寺");
        assertThat(link.lat()).isEqualTo(35.0394);

        MapsLinkResolver toElsewhere = new MapsLinkResolver(uri -> Optional.of("https://evil.example/x"));
        assertThatThrownBy(() -> toElsewhere.resolve("https://maps.app.goo.gl/AbCdEf123"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("구글 지도 링크만");
        assertThatThrownBy(() -> toElsewhere.resolve("https://10.0.0.1/maps"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> toElsewhere.resolve("링크 없음")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 리다이렉트가_끝없이_이어지면_멈춘다() {
        MapsLinkResolver loop = new MapsLinkResolver(uri -> Optional.of("https://goo.gl/again"));
        assertThatThrownBy(() -> loop.resolve("https://maps.app.goo.gl/x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 주소창에서_복사한_한자_주소도_읽는다() {
        MapsLinkResolver resolver = new MapsLinkResolver(uri -> Optional.empty());
        assertThat(resolver.resolve("https://www.google.com/maps/place/清水寺/@34.99,135.78,17z").name()).isEqualTo("清水寺");
    }
}
