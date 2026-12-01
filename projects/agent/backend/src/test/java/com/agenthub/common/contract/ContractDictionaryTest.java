package com.agenthub.common.contract;

import com.agenthub.common.error.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 契约资产一致性用例：校验 {@code contracts/dictionary.json} 与错误码枚举、接口清单自身完整性。
 *
 * <p>枚举改动后必须同步更新契约文件，否则构建失败，避免文档与实现漂移。</p>
 */
class ContractDictionaryTest {

    private static final String ENDPOINT_FIELDS = "id/method/path/auth/description";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void errorDictionaryShouldMatchEnum() throws IOException {
        JsonNode root = readContract("dictionary.json");
        JsonNode codes = root.get("errorCodes");
        assertNotNull(codes, "dictionary.json 缺少 errorCodes");
        assertTrue(codes.isArray() && !codes.isEmpty(), "dictionary.json 的 errorCodes 不能为空");

        Map<String, JsonNode> declared = new LinkedHashMap<>();
        Set<Integer> seenCodes = new HashSet<>();
        for (JsonNode node : codes) {
            String name = node.path("name").asText();
            assertTrue(!name.isBlank(), "存在缺少 name 的错误码条目");
            assertTrue(declared.put(name, node) == null, "错误码名称重复：" + name);
            assertTrue(seenCodes.add(node.path("code").asInt()), "错误码编码重复：" + name);
        }

        for (ErrorCode code : ErrorCode.values()) {
            JsonNode node = declared.remove(code.name());
            if (node == null) {
                fail("dictionary.json 缺少错误码：" + code.name());
            }
            assertEquals(code.getCode(), node.path("code").asInt(), code.name() + " 编码不一致");
            assertEquals(code.getMessage(), node.path("message").asText(), code.name() + " 文案不一致");
            assertEquals(code.getHttpStatus().value(), node.path("httpStatus").asInt(),
                    code.name() + " HTTP 状态不一致");
        }

        assertTrue(declared.isEmpty(), "dictionary.json 存在枚举中已不存在的错误码：" + declared.keySet());
    }

    @Test
    void endpointCatalogShouldBeWellFormed() throws IOException {
        JsonNode root = readContract("endpoints.json");
        JsonNode endpoints = root.get("endpoints");
        assertNotNull(endpoints, "endpoints.json 缺少 endpoints");
        assertTrue(endpoints.isArray() && !endpoints.isEmpty(), "endpoints.json 的 endpoints 不能为空");

        Set<String> ids = new HashSet<>();
        Set<String> routes = new HashSet<>();
        Set<Integer> knownCodes = new HashSet<>();
        for (ErrorCode code : ErrorCode.values()) {
            knownCodes.add(code.getCode());
        }

        for (JsonNode node : endpoints) {
            String id = node.path("id").asText();
            String method = node.path("method").asText();
            String path = node.path("path").asText();
            assertTrue(!id.isBlank() && !method.isBlank() && !path.isBlank(),
                    "接口条目缺少 " + ENDPOINT_FIELDS + "：" + node);
            assertTrue(ids.add(id), "接口编号重复：" + id);
            assertTrue(routes.add(method + " " + path), "接口路由重复：" + method + " " + path);
            assertTrue(path.startsWith("/"), "接口路径需以 / 开头：" + path);
            assertTrue(node.has("auth"), "接口缺少 auth 声明：" + id);
            assertTrue(node.has("description"), "接口缺少 description：" + id);
            for (JsonNode errorCode : node.path("errorCodes")) {
                assertTrue(knownCodes.contains(errorCode.asInt()),
                        "接口 " + id + " 引用了未定义错误码：" + errorCode.asInt());
            }
        }
    }

    /** surefire 的工作目录是后端模块根，契约资产放在仓库根目录 */
    private JsonNode readContract(String fileName) throws IOException {
        Path[] candidates = {
                Path.of("..", "contracts", fileName),
                Path.of("contracts", fileName),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return objectMapper.readTree(Files.readString(candidate, StandardCharsets.UTF_8));
            }
        }
        throw new IOException("未找到契约文件 " + fileName + "，已尝试 " + candidates[0] + " 与 " + candidates[1]);
    }
}
