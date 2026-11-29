package com.example.japantravelplanner.global.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.Objects;

/**
 * 모든 오류 응답을 {@code {"message": "..."}} 한 모양으로 바꾼다.
 * 우리가 쓴 문구(BadRequestException 등)만 그대로 보여 주고, 라이브러리·내부 오류 문구는 일반 문구로 바꾼 뒤 로그에만 남긴다.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private com.example.japantravelplanner.usage.UsageRecorder usageRecorder;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUsageRecorder(com.example.japantravelplanner.usage.UsageRecorder usageRecorder) {
        this.usageRecorder = usageRecorder;
    }

    // 우리가 쓴 검증 문구 → 400 (문구 그대로)
    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(BadRequestException e) {
        return error(HttpStatus.BAD_REQUEST, e.getMessage(), "잘못된 요청입니다.");
    }

    // 그 밖의 IllegalArgumentException(라이브러리의 NumberFormatException 등) → 400, 내부 문구는 로그에만
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("잘못된 요청: {}", e.toString());
        return error(HttpStatus.BAD_REQUEST, null, "잘못된 요청입니다.");
    }

    // 입력값 검증 실패(@Valid), 쿼리 파라미터 타입 변환 실패 → 400
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Map<String, String>> handleBindException(BindException e) {
        FieldError error = e.getBindingResult().getFieldErrors().stream().findFirst().orElse(null);

        String message;
        if (error == null) {
            message = "요청 값이 올바르지 않습니다.";
        } else if (error.isBindingFailure()) {
            // 타입 변환 실패 (예: sort=abc)
            message = error.getField() + " 값이 올바르지 않습니다: " + error.getRejectedValue();
        } else {
            // 검증 어노테이션 실패: 어노테이션에 적은 메시지 사용
            message = error.getDefaultMessage();
        }
        return error(HttpStatus.BAD_REQUEST, message, "요청 값이 올바르지 않습니다.");
    }

    // 요청 본문이 없거나 JSON 문법·날짜·선택 값이 잘못된 경우 → 400
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleNotReadable(HttpMessageNotReadableException e) {
        return error(HttpStatus.BAD_REQUEST,
                "요청 본문 형식이 올바르지 않습니다. (JSON 문법, 날짜 형식, 선택 값을 확인해주세요)", null);
    }

    // 갱신 토큰 없음·만료·폐기 → 401
    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<Map<String, String>> handleUnauthorized(UnauthorizedException e) {
        return error(HttpStatus.UNAUTHORIZED, e.getMessage(), "다시 로그인해주세요.");
    }

    // 자원 없음 → 404
    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(NotFoundException e) {
        return error(HttpStatus.NOT_FOUND, e.getMessage(), "찾을 수 없습니다.");
    }

    // 중복 등 충돌 → 409
    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<Map<String, String>> handleConflict(ConflictException e) {
        return error(HttpStatus.CONFLICT, e.getMessage(), "이미 존재합니다.");
    }

    /** Map.of는 null을 허용하지 않으므로, 메시지가 없으면 기본 문구로 대체 */
    private ResponseEntity<Map<String, String>> error(HttpStatus status, String message, String fallback) {
        String body = Objects.requireNonNullElse(message, Objects.requireNonNullElse(fallback, "오류가 발생했습니다."));
        // 요청 번호 (11-29): 화면에서 오류를 받으면 이 번호로 서버 로그를 찾는다
        String traceId = com.example.japantravelplanner.global.config.TraceIdFilter.current();
        return ResponseEntity.status(status).body(traceId == null ? Map.of("message", body)
                : Map.of("message", body, "traceId", traceId));
    }

    // 외부 AI 서비스 장애 → 503
    @ExceptionHandler(AiServiceException.class)
    public ResponseEntity<Map<String, String>> handleAiService(AiServiceException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), "AI 서비스에 일시적인 문제가 있습니다.");
    }

    // 호출 제한 초과 → 429
    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<Map<String, String>> handleTooManyRequests(TooManyRequestsException e) {
        // 상한에 걸린 기록 (11-29 비용 정책, 관리자 페이지에서 본다)
        if (usageRecorder != null) usageRecorder.limitHit(e.getCode() != null ? e.getCode() : e.getMessage());
        return error(HttpStatus.TOO_MANY_REQUESTS, e.getMessage(), "요청이 너무 많습니다.");
    }

    // 외부 지도 API 장애 → 503
    @ExceptionHandler(ExternalApiException.class)
    public ResponseEntity<Map<String, String>> handleExternalApi(ExternalApiException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), "외부 서비스에 일시적인 문제가 있습니다.");
    }

    // 처리하지 않은 예외 → 500, 내부 문구·스택은 로그에만
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleUnexpected(Exception e) throws Exception {
        // Spring 이 상태 코드를 정해 둔 예외(없는 주소 404, 허용 안 된 메서드 405 등)는 원래대로
        if (e instanceof org.springframework.web.ErrorResponse
                || e instanceof org.springframework.beans.TypeMismatchException   // ?sort=abc 같은 파라미터 타입 오류 400
                || e instanceof org.springframework.security.access.AccessDeniedException
                || e instanceof org.springframework.security.core.AuthenticationException) {
            throw e;
        }
        log.error("처리하지 못한 오류", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, null, "일시적인 문제가 발생했어요. 잠시 뒤에 다시 시도해주세요.");
    }
}
