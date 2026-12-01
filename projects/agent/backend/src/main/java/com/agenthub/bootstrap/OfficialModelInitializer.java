package com.agenthub.bootstrap;

import com.agenthub.common.crypto.SecretCipher;
import com.agenthub.config.AppProperties;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.model.entity.ModelConfig;
import com.agenthub.model.mapper.ModelConfigMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 将 {@code agenthub.models.official} 同步进 {@code model_config}。
 *
 * <p>配置文件是官方模型的唯一来源：启动时按稳定 ID 覆盖写入 {@code source=config} 的行，
 * 配置文件中已移除的条目连同会话引用一起清理。网页端对这类行只读，避免出现两份真理。</p>
 *
 * <p>Python 智能面不感知该清单：模型名、地址与密钥由 Java 逐请求透传，因此只需在 Java 维护一份。</p>
 */
@Component
public class OfficialModelInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(OfficialModelInitializer.class);

    /** 与 {@code model_config.id} / {@code conversation.default_model_id} 的 VARCHAR(26) 对齐 */
    private static final int ID_MAX = 26;
    private static final int NAME_MAX = 64;
    private static final int MODEL_NAME_MAX = 128;
    private static final int BASE_URL_MAX = 512;

    private final AppProperties properties;
    private final ModelConfigMapper modelConfigMapper;
    private final ConversationMapper conversationMapper;
    private final SecretCipher secretCipher;

    public OfficialModelInitializer(AppProperties properties,
                                    ModelConfigMapper modelConfigMapper,
                                    ConversationMapper conversationMapper,
                                    SecretCipher secretCipher) {
        this.properties = properties;
        this.modelConfigMapper = modelConfigMapper;
        this.conversationMapper = conversationMapper;
        this.secretCipher = secretCipher;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        AppProperties.Models models = properties.models();
        List<AppProperties.OfficialModel> configured = models == null || models.official() == null
                ? List.of() : models.official();
        Set<String> keep = new LinkedHashSet<>();
        for (AppProperties.OfficialModel item : configured) {
            syncOne(item, keep);
        }
        removeStale(keep);
    }

    private void syncOne(AppProperties.OfficialModel item, Set<String> keep) {
        String name = trim(item.name(), NAME_MAX);
        String modelName = trim(item.modelName(), MODEL_NAME_MAX);
        String baseUrl = trim(item.baseUrl(), BASE_URL_MAX);
        if (name == null || modelName == null || baseUrl == null) {
            log.warn("官方模型配置缺少 name/model-name/base-url，已跳过: {}", item);
            return;
        }
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            log.warn("官方模型 [{}] 的 base-url 需以 http(s):// 开头，已跳过", name);
            return;
        }
        String id = resolveId(item.id(), modelName);
        if (id == null) {
            log.warn("官方模型 [{}] 的 id 非法，已跳过", name);
            return;
        }
        if (!keep.add(id)) {
            log.warn("官方模型 id [{}] 重复，已跳过重复项 [{}]", id, name);
            return;
        }
        // 与网页创建的个人配置 ID 冲突时保持原样，避免覆盖用户数据
        ModelConfig existing = modelConfigMapper.selectById(id);
        if (existing != null && existing.getOwnerId() != null) {
            log.warn("官方模型 id [{}] 已被用户个人配置占用，已跳过", id);
            keep.remove(id);
            return;
        }

        String apiKey = item.apiKey() == null ? "" : item.apiKey().trim();
        boolean enabled = !Boolean.FALSE.equals(item.enabled());
        if (!StringUtils.hasText(apiKey)) {
            enabled = false;
            log.warn("官方模型 [{}] 未配置 API Key，已自动停用", name);
        }
        String cipher = secretCipher.encrypt(apiKey);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        if (existing == null) {
            ModelConfig config = new ModelConfig();
            config.setId(id);
            config.setName(name);
            config.setModelName(modelName);
            config.setBaseUrl(baseUrl);
            config.setApiKeyCipher(cipher);
            config.setOwnerId(null);
            config.setSource(ModelConfig.SOURCE_CONFIG);
            config.setEnabled(enabled ? 1 : 0);
            config.setCreatedAt(now);
            config.setUpdatedAt(now);
            modelConfigMapper.insert(config);
            log.info("已写入配置文件内置官方模型 [{}] {}（{}）", id, name, modelName);
            return;
        }
        modelConfigMapper.update(null, Wrappers.<ModelConfig>lambdaUpdate()
                .set(ModelConfig::getName, name)
                .set(ModelConfig::getModelName, modelName)
                .set(ModelConfig::getBaseUrl, baseUrl)
                .set(ModelConfig::getApiKeyCipher, cipher)
                .set(ModelConfig::getOwnerId, null)
                .set(ModelConfig::getSource, ModelConfig.SOURCE_CONFIG)
                .set(ModelConfig::getEnabled, enabled ? 1 : 0)
                .set(ModelConfig::getUpdatedAt, now)
                .eq(ModelConfig::getId, id));
        log.info("已按配置文件更新官方模型 [{}] {}（{}）", id, name, modelName);
    }

    /** 配置文件已移除的内置模型：清空会话引用后删除，保持「文件即真理」。 */
    private void removeStale(Set<String> keep) {
        List<ModelConfig> configRows = modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                .eq(ModelConfig::getSource, ModelConfig.SOURCE_CONFIG));
        for (ModelConfig row : configRows) {
            if (keep.contains(row.getId())) {
                continue;
            }
            conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                    .set(Conversation::getDefaultModelId, null)
                    .eq(Conversation::getDefaultModelId, row.getId()));
            modelConfigMapper.deleteById(row.getId());
            log.info("已清理配置文件不再包含的官方模型 [{}]", row.getId());
        }
    }

    private String resolveId(String configuredId, String modelName) {
        if (StringUtils.hasText(configuredId)) {
            String id = configuredId.trim();
            return id.length() <= ID_MAX ? id : null;
        }
        String slug = modelName.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "-");
        String id = "builtin." + slug;
        return id.length() <= ID_MAX ? id : id.substring(0, ID_MAX);
    }

    private String trim(String value, int max) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? null : trimmed;
    }
}
