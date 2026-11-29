package com.example.japantravelplanner.poster;

import com.example.japantravelplanner.ai.config.OpenAiProperties;
import com.example.japantravelplanner.global.exception.AiServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** OpenAI 이미지 생성 (POST /images/generations, 참고 이미지가 있으면 /images/edits). GPT 이미지 모델은 base64로만 돌려준다 */
@Slf4j
@Component
public class PosterImageClient {

    private final PosterProperties props;
    private final JsonMapper jsonMapper;
    private final RestClient restClient;

    /** OpenAI 이미지 API 클라이언트 (연결 10초, 응답은 설정한 시간까지. 그림 한 장에 수십 초) */
    // 사용량 기록 (11-29 비용 정책). 테스트에서 new 로 만들면 없다
    private com.example.japantravelplanner.usage.UsageRecorder usageRecorder;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setUsageRecorder(com.example.japantravelplanner.usage.UsageRecorder usageRecorder) {
        this.usageRecorder = usageRecorder;
    }

    private void used(com.example.japantravelplanner.usage.UsageKind kind, String detail) {
        if (usageRecorder != null) usageRecorder.call(kind, detail);
    }

    public PosterImageClient(OpenAiProperties openAi, PosterProperties props, JsonMapper jsonMapper) {
        this.props = props;
        this.jsonMapper = jsonMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(props.getTimeoutSeconds()));
        this.restClient = RestClient.builder()
                .baseUrl(openAi.getBaseUrl())
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + openAi.getApiKey())
                .build();
    }

    /** @return PNG 바이트 */
    public byte[] generate(String prompt, String size) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", props.getModel());
        body.put("prompt", prompt);
        body.put("size", size);
        body.put("quality", props.getQuality());
        body.put("output_format", "png");
        body.put("n", 1);
        long started = System.currentTimeMillis();
        try {
            String response = restClient.post().uri("/images/generations")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve().body(String.class);
            byte[] image = parse(jsonMapper, response);
            used(com.example.japantravelplanner.usage.UsageKind.AI_IMAGE, props.getModel() + " " + props.getQuality());
            log.info("[Poster] 이미지 생성 {} {} {} → {}KB, {}ms", props.getModel(), size, props.getQuality(),
                    image.length / 1024, System.currentTimeMillis() - started);
            return image;
        } catch (RestClientResponseException e) {
            log.warn("[Poster] 이미지 생성 실패 HTTP {}: {}", e.getStatusCode().value(), e.getResponseBodyAsString());
            throw new AiServiceException("포스터 이미지를 만들지 못했어요. 잠시 후 다시 시도해주세요.", e);
        } catch (RestClientException e) {
            log.warn("[Poster] 이미지 생성 연결 실패: {}", e.getMessage());
            throw new AiServiceException("포스터 이미지를 만들지 못했어요. 잠시 후 다시 시도해주세요.", e);
        }
    }

    /**
     * 참고 이미지를 붙여 그리기 (POST /images/edits, 11-22). 포스터 1장을 붙여 다른 장도 같은 캐릭터·화풍으로 그리게 한다.
     * 실패하면 AiServiceException (부르는 쪽에서 참고 없이 다시 그린다)
     */
    public byte[] edit(String prompt, String size, byte[] reference) {
        org.springframework.util.LinkedMultiValueMap<String, Object> form = new org.springframework.util.LinkedMultiValueMap<>();
        form.add("model", props.getModel());
        form.add("prompt", prompt);
        form.add("size", size);
        form.add("quality", props.getQuality());
        form.add("output_format", "png");
        form.add("n", "1");
        form.add("image[]", new org.springframework.core.io.ByteArrayResource(reference) {
            @Override
            public String getFilename() {
                return "reference.png";
            }
        });
        long started = System.currentTimeMillis();
        try {
            String response = restClient.post().uri("/images/edits")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .retrieve().body(String.class);
            byte[] image = parse(jsonMapper, response);
            used(com.example.japantravelplanner.usage.UsageKind.AI_IMAGE, props.getModel() + " " + props.getQuality());
            log.info("[Poster] 이미지 생성(참고 이미지) {} {} {} → {}KB, {}ms", props.getModel(), size, props.getQuality(),
                    image.length / 1024, System.currentTimeMillis() - started);
            return image;
        } catch (RestClientResponseException e) {
            log.warn("[Poster] 참고 이미지로 그리기 실패 HTTP {}: {}", e.getStatusCode().value(), e.getResponseBodyAsString());
            throw new AiServiceException("포스터 이미지를 만들지 못했어요. 잠시 후 다시 시도해주세요.", e);
        } catch (RestClientException e) {
            log.warn("[Poster] 참고 이미지로 그리기 연결 실패: {}", e.getMessage());
            throw new AiServiceException("포스터 이미지를 만들지 못했어요. 잠시 후 다시 시도해주세요.", e);
        }
    }

    /** 응답 JSON 의 base64 그림 → PNG 바이트. 비어 있으면 AiServiceException */
    static byte[] parse(JsonMapper mapper, String response) {
        if (response == null || response.isBlank()) throw new AiServiceException("포스터 이미지 응답이 비어 있어요.", null);
        JsonNode data = mapper.readTree(response).path("data");
        String b64 = data.isArray() && !data.isEmpty() ? data.get(0).path("b64_json").asString("") : "";
        if (b64.isEmpty()) throw new AiServiceException("포스터 이미지 응답에 그림이 없어요.", null);
        return Base64.getDecoder().decode(b64);
    }
}
