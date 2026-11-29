package com.example.japantravelplanner.trip.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * 숙소 하나 요청 (숙소 여러 곳, 11-29). 체크인 날 밤부터 체크아웃 날 아침까지.
 *
 * @param city          숙소 도시 코드 (비우면 이름·주소로 짐작, 못 하면 400)
 * @param dayTripCities 이 숙소에 묵는 동안 다녀올 당일치기 도시 (그 도시의 GET /api/regions dayTrips 중에서)
 */
public record StayDto(@NotBlank(message = "숙소 이름을 입력해주세요.") @Size(max = 255) String name,
                      @Size(max = 500, message = "숙소 주소는 500자 이하여야 합니다.") String address,
                      String city,
                      @NotNull(message = "체크인 날짜를 입력해주세요.") LocalDate checkIn,
                      @NotNull(message = "체크아웃 날짜를 입력해주세요.") LocalDate checkOut,
                      List<String> dayTripCities) {
}
