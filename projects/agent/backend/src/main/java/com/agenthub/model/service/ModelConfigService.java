package com.agenthub.model.service;

import com.agenthub.common.crypto.RsaCipher;
import com.agenthub.common.crypto.SecretCipher;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.mapper.ConversationMapper;
import com.agenthub.model.dto.SaveModelConfigRequest;
import com.agenthub.model.entity.ModelConfig;
import com.agenthub.model.mapper.ModelConfigMapper;
import com.agenthub.model.vo.ModelConfigVO;
import com.agenthub.model.vo.ModelOptionVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 自定义大模型配置管理。
 *
 * <p>配置分两类：{@code ownerId == null} 为官方配置，由管理端维护，所有用户可见可用；
 * 非空为个人配置，仅属主本人可见可用。聊天侧通过 {@link #runtime(String, String)}
 * 取解密后的明文，调用前始终校验归属，避免越权使用他人密钥。</p>
 */
@Service
public class ModelConfigService {

    private static final int NAME_MAX = 64;
    private static final int BASE_URL_MAX = 512;
    private static final int MODEL_NAME_MAX = 128;

    private final ModelConfigMapper modelConfigMapper;
    private final ConversationMapper conversationMapper;
    private final UserMapper userMapper;
    private final SecretCipher secretCipher;
    private final RsaCipher rsaCipher;

    public ModelConfigService(ModelConfigMapper modelConfigMapper,
                              ConversationMapper conversationMapper,
                              UserMapper userMapper,
                              SecretCipher secretCipher,
                              RsaCipher rsaCipher) {
        this.modelConfigMapper = modelConfigMapper;
        this.conversationMapper = conversationMapper;
        this.userMapper = userMapper;
        this.secretCipher = secretCipher;
        this.rsaCipher = rsaCipher;
    }

    /** 管理端：官方配置列表，更新时间倒序。 */
    public List<ModelConfigVO> listOfficial() {
        return modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                        .isNull(ModelConfig::getOwnerId)
                        .orderByDesc(ModelConfig::getUpdatedAt)
                        .orderByDesc(ModelConfig::getId))
                .stream()
                .map(this::toVo)
                .toList();
    }

    /** 个人配置列表，仅返回当前用户自己的配置。 */
    public List<ModelConfigVO> listMine(String userId) {
        return modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                        .eq(ModelConfig::getOwnerId, requireUserId(userId))
                        .orderByDesc(ModelConfig::getUpdatedAt)
                        .orderByDesc(ModelConfig::getId))
                .stream()
                .map(this::toVo)
                .toList();
    }

    /** 管理端：全部个人配置（含所属用户），用于归属变更。 */
    public List<ModelConfigVO> listAllPersonal() {
        return modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                        .isNotNull(ModelConfig::getOwnerId)
                        .orderByDesc(ModelConfig::getUpdatedAt)
                        .orderByDesc(ModelConfig::getId))
                .stream()
                .map(this::toVo)
                .toList();
    }

    /**
     * 管理端变更配置归属：{@code targetOwnerId == null} 表示转为官方配置，
     * 否则转为该用户的个人配置。
     */
    @Transactional
    public ModelConfigVO transfer(String id, String targetOwnerId) {
        ModelConfig config = requireConfig(id);
        String owner = StringUtils.hasText(targetOwnerId) ? targetOwnerId.trim() : null;
        if (ModelConfig.SOURCE_CONFIG.equals(config.getSource())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该模型由服务端配置文件内置，请在 application.yml 中调整后重启");
        }
        if (owner != null && userMapper.selectById(owner) == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标用户不存在");
        }
        if (owner == null ? config.getOwnerId() != null : !owner.equals(config.getOwnerId())) {
            requireNameUnique(config.getName(), owner, config.getId());
        }
        modelConfigMapper.update(null, Wrappers.<ModelConfig>lambdaUpdate()
                .set(ModelConfig::getOwnerId, owner)
                .set(ModelConfig::getSource, ModelConfig.SOURCE_WEB)
                .set(ModelConfig::getUpdatedAt, LocalDateTime.now(ZoneOffset.UTC))
                .eq(ModelConfig::getId, id));
        if (owner != null) {
            // 转为个人配置后，其他用户已选用的会话需要回退到自动路由
            conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                    .set(Conversation::getDefaultModelId, null)
                    .eq(Conversation::getDefaultModelId, id)
                    .ne(Conversation::getUserId, owner));
        }
        return toVo(requireConfig(id));
    }

    public ModelConfigVO createOfficial(SaveModelConfigRequest request) {
        return create(request, null);
    }

    public ModelConfigVO createPersonal(String userId, SaveModelConfigRequest request) {
        return create(request, requireUserId(userId));
    }

    public ModelConfigVO updateOfficial(String id, SaveModelConfigRequest request) {
        return update(requireWebManaged(requireOfficial(id)), request);
    }

    public ModelConfigVO updatePersonal(String userId, String id, SaveModelConfigRequest request) {
        return update(requirePersonal(userId, id), request);
    }

    @Transactional
    public void deleteOfficial(String id) {
        delete(requireWebManaged(requireOfficial(id)));
    }

    @Transactional
    public void deletePersonal(String userId, String id) {
        delete(requirePersonal(userId, id));
    }

    private ModelConfigVO create(SaveModelConfigRequest request, String ownerId) {
        String name = requireText(request == null ? null : request.name(), "请填写模型名称", NAME_MAX);
        String baseUrl = requireBaseUrl(request);
        String apiKey = requireText(rsaCipher.decryptIfWrapped(request == null ? null : request.apiKey()), "请填写 API Key", BASE_URL_MAX);
        String modelName = requireText(request == null ? null : request.modelName(), "请填写模型名", MODEL_NAME_MAX);
        requireNameUnique(name, ownerId, null);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        ModelConfig config = new ModelConfig();
        config.setId(Ulid.generate());
        config.setName(name);
        config.setOwnerId(ownerId);
        config.setSource(ModelConfig.SOURCE_WEB);
        config.setBaseUrl(baseUrl);
        config.setApiKeyCipher(secretCipher.encrypt(apiKey));
        config.setModelName(modelName);
        config.setEnabled(enabledOrDefault(request));
        config.setCreatedAt(now);
        config.setUpdatedAt(now);
        modelConfigMapper.insert(config);
        return toVo(config);
    }

    private ModelConfigVO update(ModelConfig existing, SaveModelConfigRequest request) {
        String name = requireText(request == null ? null : request.name(), "请填写模型名称", NAME_MAX);
        String baseUrl = requireBaseUrl(request);
        String modelName = requireText(request == null ? null : request.modelName(), "请填写模型名", MODEL_NAME_MAX);
        requireNameUnique(name, existing.getOwnerId(), existing.getId());

        ModelConfig patch = new ModelConfig();
        patch.setId(existing.getId());
        patch.setName(name);
        patch.setBaseUrl(baseUrl);
        patch.setModelName(modelName);
        patch.setEnabled(enabledOrDefault(request));
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        // 空 API Key 表示保留原密钥，避免前端回显掩码时误覆盖
        if (StringUtils.hasText(request == null ? null : request.apiKey())) {
            patch.setApiKeyCipher(secretCipher.encrypt(rsaCipher.decryptIfWrapped(request.apiKey()).trim()));
        }
        modelConfigMapper.updateById(patch);
        return toVo(requireConfig(existing.getId()));
    }

    /** 删除前清空会话引用，避免留下悬空的外键语义。 */
    private void delete(ModelConfig existing) {
        conversationMapper.update(null, Wrappers.<Conversation>lambdaUpdate()
                .set(Conversation::getDefaultModelId, null)
                .eq(Conversation::getDefaultModelId, existing.getId()));
        modelConfigMapper.deleteById(existing.getId());
    }

    /**
     * 登录用户可选择的启用模型：官方配置 + 自己的个人配置。
     */
    public List<ModelOptionVO> options(String userId) {
        return modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                        .eq(ModelConfig::getEnabled, 1)
                        .and(wrapper -> wrapper.isNull(ModelConfig::getOwnerId)
                                .or()
                                .eq(StringUtils.hasText(userId), ModelConfig::getOwnerId, userId))
                        .orderByAsc(ModelConfig::getCreatedAt)
                        .orderByAsc(ModelConfig::getId))
                .stream()
                .map(config -> new ModelOptionVO(
                        config.getId(),
                        config.getName(),
                        config.getModelName(),
                        config.getOwnerId() == null))
                .toList();
    }

    /** 会话默认模型校验：官方配置或本人配置，且必须启用。 */
    public ModelConfig requireEnabled(String id, String userId) {
        ModelConfig config = StringUtils.hasText(id) ? modelConfigMapper.selectById(id) : null;
        if (config == null || !Integer.valueOf(1).equals(config.getEnabled()) || !accessible(config, userId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "所选模型不可用");
        }
        return config;
    }

    /** 聊天侧运行时参数，API Key 已解密；解密失败视为密钥不可用。 */
    public ModelRuntime runtime(String id, String userId) {
        ModelConfig config = requireEnabled(id, userId);
        String apiKey = secretCipher.decrypt(config.getApiKeyCipher());
        if (!StringUtils.hasText(apiKey)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "所选模型不可用");
        }
        return new ModelRuntime(config.getModelName(), config.getBaseUrl(), apiKey);
    }

    private boolean accessible(ModelConfig config, String userId) {
        return config.getOwnerId() == null || config.getOwnerId().equals(userId);
    }

    /**
     * 按模型标识解析运行时参数（评测等只持有模型名的链路使用）。
     *
     * <p>官方配置优先，其次当前用户的个人配置；未匹配到或密钥不可用时返回 {@code null}，
     * 由调用方回退到智能面默认上游，避免因找不到配置而阻断执行。</p>
     */
    public ModelRuntime runtimeByName(String modelName, String userId) {
        if (!StringUtils.hasText(modelName)) {
            return null;
        }
        // owner_id 为空是官方配置，MySQL 升序时 NULL 排在最前，即官方优先
        List<ModelConfig> matched = modelConfigMapper.selectList(Wrappers.<ModelConfig>lambdaQuery()
                .eq(ModelConfig::getModelName, modelName.trim())
                .eq(ModelConfig::getEnabled, 1)
                .and(wrapper -> {
                    wrapper.isNull(ModelConfig::getOwnerId);
                    if (StringUtils.hasText(userId)) {
                        wrapper.or().eq(ModelConfig::getOwnerId, userId);
                    }
                })
                .orderByAsc(ModelConfig::getOwnerId));
        for (ModelConfig config : matched) {
            String apiKey = secretCipher.decrypt(config.getApiKeyCipher());
            if (StringUtils.hasText(apiKey)) {
                return new ModelRuntime(config.getModelName(), config.getBaseUrl(), apiKey);
            }
        }
        return null;
    }

    private ModelConfig requireConfig(String id) {
        ModelConfig config = StringUtils.hasText(id) ? modelConfigMapper.selectById(id) : null;
        if (config == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "模型配置不存在");
        }
        return config;
    }

    /** 管理端只能操作官方配置，个人配置不可见也不可改。 */
    private ModelConfig requireOfficial(String id) {
        ModelConfig config = requireConfig(id);
        if (config.getOwnerId() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "模型配置不存在");
        }
        return config;
    }

    /** 配置文件内置的官方模型只读，网页端不得改删，避免与配置文件形成两份真理。 */
    private ModelConfig requireWebManaged(ModelConfig config) {
        if (ModelConfig.SOURCE_CONFIG.equals(config.getSource())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该模型由服务端配置文件内置，请在 application.yml 中调整后重启");
        }
        return config;
    }

    /** 个人配置只能由属主本人操作，越权返回不存在，避免泄露他人配置。 */
    private ModelConfig requirePersonal(String userId, String id) {
        ModelConfig config = requireConfig(id);
        String owner = requireUserId(userId);
        if (!owner.equals(config.getOwnerId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "模型配置不存在");
        }
        return config;
    }

    private String requireUserId(String userId) {
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    /** 名称在同一归属范围内唯一：官方配置之间互斥，个人配置仅与本人类配置互斥。 */
    private void requireNameUnique(String name, String ownerId, String excludeId) {
        var query = Wrappers.<ModelConfig>lambdaQuery()
                .eq(ModelConfig::getName, name)
                .ne(StringUtils.hasText(excludeId), ModelConfig::getId, excludeId);
        if (ownerId == null) {
            query.isNull(ModelConfig::getOwnerId);
        } else {
            query.eq(ModelConfig::getOwnerId, ownerId);
        }
        Long count = modelConfigMapper.selectCount(query);
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模型名称已存在");
        }
    }

    private String requireText(String value, String message, int max) {
        String trimmed = StringUtils.hasText(value) ? value.trim() : null;
        if (trimmed == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, message);
        }
        if (trimmed.length() > max) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "字段长度不能超过 " + max + " 个字符");
        }
        return trimmed;
    }

    private String requireBaseUrl(SaveModelConfigRequest request) {
        String url = requireText(request == null ? null : request.baseUrl(), "请填写 Base URL", BASE_URL_MAX);
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Base URL 需以 http:// 或 https:// 开头");
        }
        return url;
    }

    private int enabledOrDefault(SaveModelConfigRequest request) {
        return request == null || !Boolean.FALSE.equals(request.enabled()) ? 1 : 0;
    }

    /** 只保留前后少量字符，长度不足时统一返回 ****。 */
    private String mask(String secret) {
        if (secret == null || secret.length() < 8) {
            return "****";
        }
        return secret.substring(0, 3) + "****" + secret.substring(secret.length() - 4);
    }

    private ModelConfigVO toVo(ModelConfig config) {
        String plainKey = secretCipher.decrypt(config.getApiKeyCipher());
        return new ModelConfigVO(
                config.getId(),
                config.getName(),
                config.getBaseUrl(),
                config.getModelName(),
                Integer.valueOf(1).equals(config.getEnabled()),
                config.getOwnerId() == null,
                ModelConfig.SOURCE_CONFIG.equals(config.getSource()),
                config.getOwnerId(),
                ownerName(config.getOwnerId()),
                mask(plainKey),
                config.getUpdatedAt() == null
                        ? null
                        : config.getUpdatedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    private String ownerName(String ownerId) {
        if (ownerId == null) {
            return null;
        }
        User user = userMapper.selectById(ownerId);
        if (user == null) {
            return null;
        }
        return StringUtils.hasText(user.getNickname()) ? user.getNickname() : user.getUsername();
    }

    /**
     * @param modelName 模型名，直接透传给上游
     * @param baseUrl   OpenAI 兼容接口地址
     * @param apiKey    解密后的明文密钥
     */
    public record ModelRuntime(String modelName, String baseUrl, String apiKey) {
    }
}
