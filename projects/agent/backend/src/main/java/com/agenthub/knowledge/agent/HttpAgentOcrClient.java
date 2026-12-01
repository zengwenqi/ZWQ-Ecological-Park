package com.agenthub.knowledge.agent;

import com.agenthub.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * 调用 Python 智能面扫描件 OCR 内部接口 {@code POST /internal/v1/rag/ocr/extract}。
 *
 * <p>OCR 依赖本机模型推理，耗时与页数线性相关，因此使用独立超时，
 * 不复用召回或入库索引的超时配置。请求以 {@code stream=true} 走 NDJSON，
 * 逐页读取进度事件并回传给入库流水线。</p>
 */
@Component
@ConditionalOnProperty(prefix = "agenthub.agent", name = "ocr-enabled",
        havingValue = "true", matchIfMissing = true)
public class HttpAgentOcrClient implements OcrClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAgentOcrClient.class);
    private static final String OCR_PATH = "/internal/v1/rag/ocr/extract";
    private static final int ERROR_SNIPPET_MAX = 512;

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public HttpAgentOcrClient(AppProperties properties, ObjectMapper objectMapper) {
        this(buildClient(properties), objectMapper);
    }

    HttpAgentOcrClient(RestClient.Builder builder, ObjectMapper objectMapper) {
        this.restClient = builder.build();
        this.objectMapper = objectMapper;
    }

    private static RestClient.Builder buildClient(AppProperties properties) {
        AppProperties.Agent agent = properties.agent();
        int timeoutMillis = (int) agent.ocrTimeout().toMillis();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(1000, timeoutMillis));
        factory.setReadTimeout(timeoutMillis);
        return RestClient.builder()
                .baseUrl(agent.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Internal-Token", agent.internalToken());
    }

    @Override
    public OcrResult extractPdf(byte[] content, String filename, Integer dpi, Integer maxPages,
                                PageProgress progress) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename == null || filename.isBlank() ? "document.pdf" : filename;
            }
        });
        body.add("stream", "true");
        if (dpi != null && dpi > 0) {
            body.add("dpi", String.valueOf(dpi));
        }
        if (maxPages != null && maxPages > 0) {
            body.add("maxPages", String.valueOf(maxPages));
        }

        try {
            OcrResult result = restClient.post()
                    .uri(OCR_PATH)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status != 200) {
                            throw new OcrException("智能面 OCR 接口 HTTP " + status + ": "
                                    + snippet(response.getBody()));
                        }
                        try (BufferedReader reader = new BufferedReader(
                                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
                            String line;
                            while ((line = reader.readLine()) != null) {
                                if (line.isBlank()) {
                                    continue;
                                }
                                JsonNode node = objectMapper.readTree(line);
                                String type = node.path("type").asText("");
                                switch (type) {
                                    case "progress" -> {
                                        if (progress != null) {
                                            progress.onPage(node.path("page").asInt(),
                                                    node.path("pages").asInt(),
                                                    node.path("total").asInt());
                                        }
                                    }
                                    case "error" -> throw new OcrException(
                                            "智能面 OCR 接口错误码 " + node.path("code").asInt(-1)
                                                    + ": " + node.path("message").asText(""));
                                    case "result" -> {
                                        JsonNode data = node.path("data");
                                        return new OcrResult(
                                                data.path("pageCount").asInt(0),
                                                data.path("processedPages").asInt(0),
                                                data.path("ocrPages").asInt(0),
                                                data.path("textChars").asInt(0),
                                                data.path("truncated").asBoolean(false),
                                                data.path("text").asText(""));
                                    }
                                    default -> {
                                        // 未知事件类型忽略，保持向前兼容
                                    }
                                }
                            }
                        }
                        throw new OcrException("智能面 OCR 流未返回结果");
                    });
            log.info("扫描件 OCR 完成 filename={} pages={} processed={} ocrPages={} chars={} truncated={}",
                    filename, result.pageCount(), result.processedPages(), result.ocrPages(),
                    result.textChars(), result.truncated());
            return result;
        } catch (OcrException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new OcrException("调用智能面 OCR 接口失败: " + ex.getMessage(), ex);
        }
    }

    private static String snippet(InputStream body) {
        if (body == null) {
            return "";
        }
        try (InputStream in = body) {
            byte[] buffer = in.readNBytes(ERROR_SNIPPET_MAX);
            return new String(buffer, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }
}
