package com.agenthub.prompt.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.prompt.agent.HttpPromptAgentClient;
import com.agenthub.prompt.dto.CreatePromptRequest;
import com.agenthub.prompt.dto.CreatePromptVersionRequest;
import com.agenthub.prompt.entity.PromptDefinition;
import com.agenthub.prompt.entity.PromptVersion;
import com.agenthub.prompt.mapper.PromptDefinitionMapper;
import com.agenthub.prompt.mapper.PromptVersionMapper;
import com.agenthub.prompt.vo.PromptDetailVO;
import com.agenthub.prompt.vo.PromptListVO;
import com.agenthub.prompt.vo.PromptPublishVO;
import com.agenthub.prompt.vo.PromptRollbackVO;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.service.AuditLogService;
import com.agenthub.tool.service.ToolAccessService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Prompt 版本管理，接口见 05 §12.9 与 04 §5。
 *
 * <p>新建版本固定为 {@code draft}，版本号按 {@code prompt_key} 递增；
 * 发布与回滚在同一事务内先把同键其它 {@code active} 置为 {@code archived}，
 * 保证任一时刻同键只有一个启用版本。</p>
 */
@Service
public class PromptService {

    private static final Logger log = LoggerFactory.getLogger(PromptService.class);

    private static final int CHANGE_NOTE_MAX = 255;
    private static final int PROMPT_KEY_MAX = 64;

    /** 已知模板键的中文名称，未知键回退为键本身 */
    private static final Map<String, String> PROMPT_NAMES = Map.ofEntries(
            Map.entry("chat.system", "对话主系统提示"),
            Map.entry("rag.answer", "知识库问答"),
            Map.entry("route.classifier", "意图分类"),
            Map.entry("query.rewrite", "查询改写"),
            Map.entry("summary.rolling", "会话摘要"),
            Map.entry("memory.extract", "长期记忆抽取"),
            Map.entry("eval.faithfulness", "忠实度评分"),
            Map.entry("eval.relevance", "相关性评分"),
            Map.entry("eval.context_precision", "上下文精度评分"),
            Map.entry("workflow.llm.default", "工作流默认 LLM 节点"));

    /** 已知模板键的用途说明，未登记定义时兜底展示 */
    private static final Map<String, String> PROMPT_DESCRIPTIONS = Map.of(
            "chat.system", "普通对话使用的系统提示词（不走知识库时生效）",
            "rag.answer", "知识库深度问答使用的系统提示词（走检索路径时生效）");

    private final PromptVersionMapper promptVersionMapper;
    private final PromptDefinitionMapper promptDefinitionMapper;
    private final ToolAccessService accessService;
    private final AuditLogService auditLogService;
    private final AppProperties properties;
    private final HttpPromptAgentClient promptAgentClient;

    public PromptService(PromptVersionMapper promptVersionMapper,
                         PromptDefinitionMapper promptDefinitionMapper,
                         ToolAccessService accessService,
                         AuditLogService auditLogService,
                         AppProperties properties,
                         HttpPromptAgentClient promptAgentClient) {
        this.promptVersionMapper = promptVersionMapper;
        this.promptDefinitionMapper = promptDefinitionMapper;
        this.accessService = accessService;
        this.auditLogService = auditLogService;
        this.properties = properties;
        this.promptAgentClient = promptAgentClient;
    }

    public PromptListVO list() {
        return listInternal(false);
    }

    /**
     * 工作流编辑器可选模板：仅返回存在启用版本的模板键，普通用户可直接选择。
     */
    public PromptListVO listAvailable() {
        return listInternal(true);
    }

    private PromptListVO listInternal(boolean onlyActive) {
        List<PromptVersion> rows = promptVersionMapper.selectList(Wrappers.<PromptVersion>lambdaQuery()
                .orderByAsc(PromptVersion::getPromptKey)
                .orderByDesc(PromptVersion::getVersion));
        Map<String, PromptDefinition> definitions = new LinkedHashMap<>();
        for (PromptDefinition definition : promptDefinitionMapper.selectList(null)) {
            definitions.put(definition.getPromptKey(), definition);
        }
        Map<String, List<PromptVersion>> grouped = new TreeMap<>();
        for (PromptVersion row : rows) {
            grouped.computeIfAbsent(row.getPromptKey(), key -> new ArrayList<>()).add(row);
        }
        List<PromptListVO.PromptSummaryVO> items = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<PromptVersion>> entry : grouped.entrySet()) {
            String key = entry.getKey();
            List<PromptVersion> versions = entry.getValue();
            Integer activeVersion = null;
            long updatedAt = 0L;
            for (PromptVersion version : versions) {
                if (PromptVersion.STATUS_ACTIVE.equals(version.getStatus())) {
                    activeVersion = version.getVersion();
                }
                updatedAt = Math.max(updatedAt, toMillis(version.getCreatedAt()));
            }
            if (onlyActive && activeVersion == null) {
                continue;
            }
            items.add(new PromptListVO.PromptSummaryVO(key, displayName(key, definitions.get(key)),
                    displayDescription(key, definitions.get(key)), activeVersion, updatedAt));
        }
        return new PromptListVO(items);
    }

    /**
     * 新建 Prompt 模板键：写入模板定义并创建首个草稿版本（待发布后才生效）。
     */
    @Transactional
    public PromptDetailVO.PromptVersionVO createPrompt(AuthPrincipal principal,
                                                       CreatePromptRequest request) {
        accessService.requireAdmin(principal);
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        String promptKey = requireKey(request.key());
        boolean keyExists = promptVersionMapper.selectCount(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptKey)) > 0
                || promptDefinitionMapper.selectById(promptKey) != null;
        if (keyExists) {
            throw new BusinessException(ErrorCode.PROMPT_KEY_DUPLICATE);
        }
        String content = request.content();
        Map<String, Object> variables = normalizeVariables(request.variables());
        PromptTemplateValidator.validate(content, variables);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        PromptDefinition definition = new PromptDefinition();
        definition.setPromptKey(promptKey);
        definition.setName(StringUtils.hasText(request.name()) ? request.name().trim() : promptKey);
        definition.setDescription(request.description() == null ? "" : request.description().trim());
        definition.setCreatedBy(principal.userId());
        definition.setCreatedAt(now);
        promptDefinitionMapper.insert(definition);

        PromptVersion entity = new PromptVersion();
        entity.setId(Ulid.generate());
        entity.setPromptKey(promptKey);
        entity.setVersion(0);
        entity.setContent(content);
        entity.setVariablesJson(variables);
        entity.setStatus(PromptVersion.STATUS_DRAFT);
        entity.setHash(PromptTemplateValidator.hash(content));
        entity.setChangeNote(truncate(request.changeNote(), CHANGE_NOTE_MAX));
        entity.setCreatedBy(principal.userId());
        entity.setCreatedAt(now);
        promptVersionMapper.insert(entity);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", promptKey);
        detail.put("name", definition.getName());
        detail.put("version", 0);
        detail.put("hash", entity.getHash());
        detail.put("status", entity.getStatus());
        auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_CREATE,
                "prompt", promptKey, detail, true);
        log.info("Prompt 新建模板 admin={} key={} name={}", principal.userId(), promptKey,
                definition.getName());
        return toVo(entity);
    }

    /**
     * 删除草稿或归档版本；生效中版本禁止删除。删除最后一个版本时一并移除模板定义。
     */
    @Transactional
    public void deleteVersion(AuthPrincipal principal, String key, int version) {
        accessService.requireAdmin(principal);
        String promptKey = requireKey(key);
        PromptVersion target = requireVersion(promptKey, version);
        if (!PromptVersion.STATUS_DRAFT.equals(target.getStatus())) {
            throw new BusinessException(PromptVersion.STATUS_ACTIVE.equals(target.getStatus())
                    ? ErrorCode.PROMPT_ACTIVE_CANNOT_DELETE
                    : ErrorCode.PROMPT_ARCHIVED_CANNOT_DELETE);
        }
        promptVersionMapper.deleteById(target.getId());

        long remaining = promptVersionMapper.selectCount(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptKey));
        if (remaining == 0) {
            promptDefinitionMapper.deleteById(promptKey);
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", promptKey);
        detail.put("version", version);
        detail.put("status", target.getStatus());
        detail.put("templateRemoved", remaining == 0);
        auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_DELETE,
                "prompt", promptKey, detail, true);
        log.info("Prompt 删除版本 admin={} key={} version={} 剩余版本={}",
                principal.userId(), promptKey, version, remaining);
    }

    public PromptDetailVO detail(String key) {
        List<PromptVersion> versions = promptVersionMapper.selectList(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, key)
                .orderByDesc(PromptVersion::getVersion));
        if (versions.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Prompt 模板不存在");
        }
        List<PromptDetailVO.PromptVersionVO> items = versions.stream()
                .map(PromptService::toVo)
                .toList();
        return new PromptDetailVO(key, items);
    }

    public PromptDetailVO.PromptVersionVO createVersion(AuthPrincipal principal,
                                                        String key,
                                                        CreatePromptVersionRequest request) {
        accessService.requireAdmin(principal);
        String promptKey = requireKey(key);
        String content = request == null ? null : request.content();
        Map<String, Object> variables = normalizeVariables(request == null ? null : request.variables());
        PromptTemplateValidator.validate(content, variables);

        // 每个模板只保留一份草稿：已存在草稿时直接覆盖，避免产生 v1、v2 多份草稿后删除留号段空洞
        PromptVersion draft = promptVersionMapper.selectOne(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptKey)
                .eq(PromptVersion::getStatus, PromptVersion.STATUS_DRAFT)
                .orderByDesc(PromptVersion::getVersion)
                .last("LIMIT 1"));
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (draft != null) {
            String note = truncate(request.changeNote(), CHANGE_NOTE_MAX);
            String hash = PromptTemplateValidator.hash(content);
            // 走实体更新以复用 variablesJson 的 JacksonTypeHandler，包装器 set 会把 Map 当二进制串写入
            PromptVersion patch = new PromptVersion();
            patch.setId(draft.getId());
            patch.setContent(content);
            patch.setVariablesJson(variables);
            patch.setHash(hash);
            patch.setChangeNote(note);
            patch.setCreatedBy(principal.userId());
            patch.setCreatedAt(now);
            promptVersionMapper.updateById(patch);
            if (variables == null) {
                // updateById 默认忽略 null，变量定义被清空时需显式置空
                promptVersionMapper.update(null, Wrappers.<PromptVersion>lambdaUpdate()
                        .eq(PromptVersion::getId, draft.getId())
                        .setSql("variables_json = NULL"));
            }

            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("key", promptKey);
            detail.put("version", draft.getVersion());
            detail.put("hash", hash);
            detail.put("status", PromptVersion.STATUS_DRAFT);
            detail.put("overwrite", true);
            auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_CREATE,
                    "prompt", promptKey, detail, true);
            log.info("Prompt 覆盖草稿 admin={} key={} version={} hash={}",
                    principal.userId(), promptKey, draft.getVersion(), hash);
            draft.setContent(content);
            draft.setVariablesJson(variables);
            draft.setHash(hash);
            draft.setChangeNote(note);
            draft.setCreatedBy(principal.userId());
            draft.setCreatedAt(now);
            return toVo(draft);
        }

        // 草稿不占用正式版本号，发布时才分配；仅对历史草稿保留其原有编号
        PromptVersion entity = new PromptVersion();
        entity.setId(Ulid.generate());
        entity.setPromptKey(promptKey);
        entity.setVersion(0);
        entity.setContent(content);
        entity.setVariablesJson(variables);
        entity.setStatus(PromptVersion.STATUS_DRAFT);
        entity.setHash(PromptTemplateValidator.hash(content));
        entity.setChangeNote(truncate(request.changeNote(), CHANGE_NOTE_MAX));
        entity.setCreatedBy(principal.userId());
        entity.setCreatedAt(now);
        promptVersionMapper.insert(entity);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", promptKey);
        detail.put("version", 0);
        detail.put("hash", entity.getHash());
        detail.put("status", entity.getStatus());
        auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_CREATE,
                "prompt", promptKey, detail, true);
        log.info("Prompt 新建草稿 admin={} key={} hash={}",
                principal.userId(), promptKey, entity.getHash());
        return toVo(entity);
    }

    @Transactional
    public PromptPublishVO publish(AuthPrincipal principal, String key, int version) {
        accessService.requireAdmin(principal);
        String promptKey = requireKey(key);
        PromptVersion target = requireVersion(promptKey, version);
        // 草稿在发布时才分配正式版本号，保证编号只随发布递增、不出现空洞
        int publishVersion = target.getVersion() <= 0 ? nextVersion(promptKey) : target.getVersion();
        if (publishVersion != target.getVersion()) {
            promptVersionMapper.update(null, Wrappers.<PromptVersion>lambdaUpdate()
                    .eq(PromptVersion::getId, target.getId())
                    .set(PromptVersion::getVersion, publishVersion));
            target.setVersion(publishVersion);
        }
        archiveOthers(promptKey, publishVersion);
        activate(target);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", promptKey);
        detail.put("activeVersion", publishVersion);
        detail.put("hash", target.getHash());
        auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_PUBLISH,
                "prompt", promptKey, detail, true);
        log.info("Prompt 发布 admin={} key={} version={}", principal.userId(), promptKey, publishVersion);
        invalidateCacheAfterCommit(promptKey);
        return new PromptPublishVO(promptKey, publishVersion, target.getHash());
    }

    @Transactional
    public PromptRollbackVO rollback(AuthPrincipal principal, String key, Integer version) {
        accessService.requireAdmin(principal);
        String promptKey = requireKey(key);
        if (version == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回滚目标版本不能为空");
        }
        PromptVersion target = requireVersion(promptKey, version);
        if (!StringUtils.hasText(target.getContent())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Prompt 版本不存在或内容不完整");
        }
        if (PromptVersion.STATUS_DRAFT.equals(target.getStatus())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "草稿尚未发布，不能作为回滚目标，请先发布");
        }
        archiveOthers(promptKey, version);
        activate(target);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", promptKey);
        detail.put("activeVersion", version);
        auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_ROLLBACK,
                "prompt", promptKey, detail, true);
        log.info("Prompt 回滚 admin={} key={} version={}", principal.userId(), promptKey, version);
        invalidateCacheAfterCommit(promptKey);
        return new PromptRollbackVO(promptKey, version);
    }

    /**
     * 撤销最近一次回滚/发布带来的生效切换：目标版本重新生效，
     * 当前生效版本还原为它被激活前的状态（草稿仍是草稿，而非一律归档）。
     */
    @Transactional
    public PromptRollbackVO restore(AuthPrincipal principal, String key, Integer version) {
        accessService.requireAdmin(principal);
        String promptKey = requireKey(key);
        if (version == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "还原目标版本不能为空");
        }
        PromptVersion target = requireVersion(promptKey, version);
        if (!StringUtils.hasText(target.getContent())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Prompt 版本不存在或内容不完整");
        }

        List<PromptVersion> actives = promptVersionMapper.selectList(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptKey)
                .eq(PromptVersion::getStatus, PromptVersion.STATUS_ACTIVE)
                .ne(PromptVersion::getVersion, version));
        boolean draftExists = promptVersionMapper.selectCount(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptKey)
                .eq(PromptVersion::getStatus, PromptVersion.STATUS_DRAFT)) > 0;
        for (PromptVersion active : actives) {
            String restored = StringUtils.hasText(active.getPreviousStatus())
                    ? active.getPreviousStatus()
                    : PromptVersion.STATUS_ARCHIVED;
            if (PromptVersion.STATUS_DRAFT.equals(restored) && draftExists) {
                // 期间已另建草稿时直接归档，避免出现两份草稿
                restored = PromptVersion.STATUS_ARCHIVED;
            }
            var update = Wrappers.<PromptVersion>lambdaUpdate()
                    .eq(PromptVersion::getId, active.getId())
                    .set(PromptVersion::getStatus, restored)
                    .set(PromptVersion::getPreviousStatus, null);
            if (PromptVersion.STATUS_DRAFT.equals(restored)) {
                // 草稿不占用正式版本号，还原为草稿时释放编号
                update.set(PromptVersion::getVersion, 0);
            }
            promptVersionMapper.update(null, update);
            draftExists = draftExists || PromptVersion.STATUS_DRAFT.equals(restored);
        }
        activate(target);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", promptKey);
        detail.put("restoredVersion", version);
        detail.put("undo", true);
        auditLogService.record(principal.userId(), AuditLog.ACTION_PROMPT_ROLLBACK,
                "prompt", promptKey, detail, true);
        log.info("Prompt 撤销回滚 admin={} key={} version={}", principal.userId(), promptKey, version);
        invalidateCacheAfterCommit(promptKey);
        return new PromptRollbackVO(promptKey, version);
    }

    /**
     * 工作流 V10 校验：按版本 ID 或模板键判断是否存在启用版本。
     */
    public boolean isAvailable(String promptRef) {
        if (!StringUtils.hasText(promptRef)) {
            return true;
        }
        PromptVersion byId = promptVersionMapper.selectById(promptRef.trim());
        if (byId != null) {
            return PromptVersion.STATUS_ACTIVE.equals(byId.getStatus());
        }
        return promptVersionMapper.selectCount(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptRef.trim())
                .eq(PromptVersion::getStatus, PromptVersion.STATUS_ACTIVE)) > 0;
    }

    /**
     * 取启用模板内容：优先版本 ID，其次模板键的启用版本；找不到返回 null。
     */
    public String resolveContent(String promptRef) {
        if (!StringUtils.hasText(promptRef)) {
            return null;
        }
        PromptVersion byId = promptVersionMapper.selectById(promptRef.trim());
        if (byId != null && PromptVersion.STATUS_ACTIVE.equals(byId.getStatus())) {
            return byId.getContent();
        }
        List<PromptVersion> rows = promptVersionMapper.selectList(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptRef.trim())
                .eq(PromptVersion::getStatus, PromptVersion.STATUS_ACTIVE)
                .orderByDesc(PromptVersion::getVersion)
                .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0).getContent();
    }

    /**
     * 发布/回滚提交后通知 Python 清除本地缓存（I-23）；失败只告警，不阻断业务。
     */
    private void invalidateCacheAfterCommit(String promptKey) {
        if (properties.agent().mockEnabled()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            promptAgentClient.invalidate(List.of(promptKey));
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                promptAgentClient.invalidate(List.of(promptKey));
            }
        });
    }

    private Integer maxVersion(String promptKey) {
        List<PromptVersion> rows = promptVersionMapper.selectList(Wrappers.<PromptVersion>lambdaQuery()
                .select(PromptVersion::getVersion)
                .eq(PromptVersion::getPromptKey, promptKey)
                .ne(PromptVersion::getStatus, PromptVersion.STATUS_DRAFT)
                .orderByDesc(PromptVersion::getVersion)
                .last("LIMIT 1"));
        return rows.isEmpty() ? null : rows.get(0).getVersion();
    }

    /** 下一个正式版本号：仅基于已发布历史计算，草稿不参与 */
    private int nextVersion(String promptKey) {
        Integer max = maxVersion(promptKey);
        return max == null ? 1 : max + 1;
    }

    private PromptVersion requireVersion(String promptKey, int version) {
        PromptVersion target = promptVersionMapper.selectOne(Wrappers.<PromptVersion>lambdaQuery()
                .eq(PromptVersion::getPromptKey, promptKey)
                .eq(PromptVersion::getVersion, version));
        if (target == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Prompt 版本不存在");
        }
        return target;
    }

    private void archiveOthers(String promptKey, int version) {
        promptVersionMapper.update(null, Wrappers.<PromptVersion>lambdaUpdate()
                .eq(PromptVersion::getPromptKey, promptKey)
                .eq(PromptVersion::getStatus, PromptVersion.STATUS_ACTIVE)
                .ne(PromptVersion::getVersion, version)
                .set(PromptVersion::getStatus, PromptVersion.STATUS_ARCHIVED));
    }

    private void activate(PromptVersion target) {
        if (PromptVersion.STATUS_ACTIVE.equals(target.getStatus())) {
            return;
        }
        PromptVersion patch = new PromptVersion();
        patch.setId(target.getId());
        patch.setStatus(PromptVersion.STATUS_ACTIVE);
        // 记录生效前状态，供撤销时还原
        patch.setPreviousStatus(target.getStatus());
        promptVersionMapper.updateById(patch);
    }

    /**
     * 归一化变量定义，兼容三种写法：
     * <ul>
     *   <li>标准对象：{@code {"question": {"type": "string"}}}</li>
     *   <li>带 variable_schema 数组：{@code {"variable_schema": [{"key": "{{question}}"}]}}</li>
     *   <li>键自带花括号：{@code {"{{question}}": {...}}}</li>
     * </ul>
     */
    static Map<String, Object> normalizeVariables(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        Object schema = raw.get("variable_schema");
        if (schema instanceof List<?> items) {
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> meta)) {
                    continue;
                }
                Object rawKey = meta.get("key") != null ? meta.get("key") : meta.get("name");
                String name = stripBraces(rawKey == null ? "" : String.valueOf(rawKey));
                if (name.isEmpty()) {
                    continue;
                }
                Map<String, Object> definition = new LinkedHashMap<>();
                definition.put("type", meta.get("type") == null ? "string" : meta.get("type"));
                definition.put("required", meta.get("required") == null ? false : meta.get("required"));
                Object desc = meta.get("desc") != null ? meta.get("desc") : meta.get("description");
                if (desc != null) {
                    definition.put("description", desc);
                }
                result.put(name, definition);
            }
            return result;
        }
        raw.forEach((key, value) -> result.put(stripBraces(key), value));
        return result;
    }

    private static String stripBraces(String key) {
        if (key == null) {
            return "";
        }
        return key.replace("{", "").replace("}", "").trim();
    }

    /** 展示名优先取模板定义，其次内置中文名，最后回退键本身 */
    private static String displayName(String key, PromptDefinition definition) {
        if (definition != null && StringUtils.hasText(definition.getName())) {
            return definition.getName();
        }
        return PROMPT_NAMES.getOrDefault(key, key);
    }

    /** 用途说明优先取模板定义，其次内置说明，最后为空 */
    private static String displayDescription(String key, PromptDefinition definition) {
        if (definition != null && StringUtils.hasText(definition.getDescription())) {
            return definition.getDescription();
        }
        return PROMPT_DESCRIPTIONS.getOrDefault(key, "");
    }

    private static String requireKey(String key) {
        if (!StringUtils.hasText(key)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Prompt 模板键不能为空");
        }
        String trimmed = key.trim();
        if (trimmed.length() > PROMPT_KEY_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "Prompt 模板键长度不能超过 64");
        }
        return trimmed;
    }

    private static PromptDetailVO.PromptVersionVO toVo(PromptVersion entity) {
        return new PromptDetailVO.PromptVersionVO(
                entity.getId(),
                entity.getVersion() == null ? 0 : entity.getVersion(),
                entity.getStatus(),
                entity.getHash(),
                entity.getChangeNote() == null ? "" : entity.getChangeNote(),
                entity.getCreatedBy() == null ? "" : entity.getCreatedBy(),
                toMillis(entity.getCreatedAt()),
                entity.getContent() == null ? "" : entity.getContent(),
                entity.getVariablesJson());
    }

    private static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
