package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.notification.NotificationService;
import com.agenthub.notification.entity.Notification;
import com.agenthub.tool.dto.CreateMcpServerRequest;
import com.agenthub.tool.dto.CreateMcpTemplateRequest;
import com.agenthub.tool.dto.InstallTemplateRequest;
import com.agenthub.tool.dto.PublishTemplateVersionRequest;
import com.agenthub.tool.dto.RateTemplateRequest;
import com.agenthub.tool.dto.ReviewMcpTemplateRequest;
import com.agenthub.tool.dto.UpdateMcpTemplateRequest;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.entity.McpServer;
import com.agenthub.tool.entity.McpTemplate;
import com.agenthub.tool.entity.McpTemplateRating;
import com.agenthub.tool.entity.McpTemplateVersion;
import com.agenthub.tool.entity.TemplateParam;
import com.agenthub.tool.entity.TemplateParams;
import com.agenthub.tool.entity.ToolCallLog;
import com.agenthub.tool.mapper.McpServerMapper;
import com.agenthub.tool.mapper.McpTemplateMapper;
import com.agenthub.tool.mapper.McpTemplateRatingMapper;
import com.agenthub.tool.mapper.McpTemplateVersionMapper;
import com.agenthub.tool.mapper.ToolCallLogMapper;
import com.agenthub.tool.vo.McpInstallResultVO;
import com.agenthub.tool.vo.McpMarketRankingVO;
import com.agenthub.tool.vo.McpRatingVO;
import com.agenthub.tool.vo.McpServerVO;
import com.agenthub.tool.vo.McpTemplateDetailVO;
import com.agenthub.tool.vo.McpTemplateListVO;
import com.agenthub.tool.vo.McpTemplateVO;
import com.agenthub.tool.vo.McpTemplateVersionVO;
import com.agenthub.tool.vo.McpUpgradeResultVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.agenthub.user.service.UserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * MCP 服务市场：内置模板目录、一键安装/卸载、版本升级、评分与使用排行。
 *
 * <p>安装复用 {@link McpServerService#create} 的校验、注册、同步与授权链路，
 * 额外在 {@code mcp_server} 记录来源模板与安装版本，用于市场展示可升级状态。</p>
 *
 * <p>模板提交对全部登录用户开放：管理员提交即审核通过（快速路径），
 * 普通用户提交进入 pending 队列，管理员审核通过后才对市场可见；
 * 提交者可编辑/发版自己的 pending/rejected 模板并重新送审。</p>
 */
@Service
public class McpMarketService {

    private static final Logger log = LoggerFactory.getLogger(McpMarketService.class);

    private static final int DEFAULT_TIMEOUT_MS = 10_000;
    private static final int MAX_RANKING = 20;
    private static final String DEFAULT_CATEGORY = "general";
    private static final String DEFAULT_CHANGELOG = "首个版本";
    private static final int PAGE_SIZE_MAX = 100;

    private final McpTemplateMapper templateMapper;
    private final McpTemplateVersionMapper versionMapper;
    private final McpTemplateRatingMapper ratingMapper;
    private final McpServerMapper serverMapper;
    private final ToolCallLogMapper callLogMapper;
    private final McpServerService serverService;
    private final ToolAccessService accessService;
    private final AuditLogService auditLogService;
    private final UserService userService;
    private final UserMapper userMapper;
    private final NotificationService notificationService;

    public McpMarketService(McpTemplateMapper templateMapper,
                            McpTemplateVersionMapper versionMapper,
                            McpTemplateRatingMapper ratingMapper,
                            McpServerMapper serverMapper,
                            ToolCallLogMapper callLogMapper,
                            McpServerService serverService,
                            ToolAccessService accessService,
                            AuditLogService auditLogService,
                            UserService userService,
                            UserMapper userMapper,
                            NotificationService notificationService) {
        this.templateMapper = templateMapper;
        this.versionMapper = versionMapper;
        this.ratingMapper = ratingMapper;
        this.serverMapper = serverMapper;
        this.callLogMapper = callLogMapper;
        this.serverService = serverService;
        this.accessService = accessService;
        this.auditLogService = auditLogService;
        this.userService = userService;
        this.userMapper = userMapper;
        this.notificationService = notificationService;
    }

    /**
     * 模板列表：管理员可见全部（含下架与待审核），普通用户仅见审核通过且上架的模板。
     */
    public McpTemplateListVO list(AuthPrincipal principal, String keyword, String category) {
        boolean admin = accessService.isAdmin(principal.role());
        String trimmedKeyword = StringUtils.hasText(keyword) ? keyword.trim() : null;
        var query = Wrappers.<McpTemplate>lambdaQuery()
                .eq(!admin, McpTemplate::getEnabled, true)
                .eq(!admin, McpTemplate::getReviewStatus, McpTemplate.REVIEW_APPROVED)
                .eq(StringUtils.hasText(category), McpTemplate::getCategory, category)
                .and(trimmedKeyword != null, wrapper -> wrapper
                        .like(McpTemplate::getName, trimmedKeyword)
                        .or().like(McpTemplate::getSlug, trimmedKeyword)
                        .or().like(McpTemplate::getSummary, trimmedKeyword))
                .orderByDesc(McpTemplate::getInstallCount)
                .orderByDesc(McpTemplate::getCreatedAt);
        List<McpTemplate> templates = templateMapper.selectList(query);
        Map<String, McpServer> installed = installedByTemplate();
        Map<String, Integer> myScores = myScores(principal.userId(),
                templates.stream().map(McpTemplate::getId).toList());
        List<McpTemplateVO> items = templates.stream()
                .map(template -> toVo(template, installed.get(template.getId()),
                        myScores.get(template.getId())))
                .toList();
        return new McpTemplateListVO(items);
    }

    public McpTemplateDetailVO detail(AuthPrincipal principal, String templateId) {
        McpTemplate template = requireTemplate(templateId);
        boolean admin = accessService.isAdmin(principal.role());
        if (!admin && !McpTemplate.REVIEW_APPROVED.equals(template.getReviewStatus())
                && !principal.userId().equals(template.getCreatedBy())) {
            // 未过审模板对非提交者不可见，不暴露存在性
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_NOT_FOUND);
        }
        McpServer server = installedServer(templateId);
        Integer myScore = myScore(templateId, principal.userId());
        List<McpTemplateVersionVO> versions = versionMapper.selectList(Wrappers.<McpTemplateVersion>lambdaQuery()
                        .eq(McpTemplateVersion::getTemplateId, templateId)
                        .orderByDesc(McpTemplateVersion::getCreatedAt))
                .stream().map(this::toVersionVo).toList();
        return new McpTemplateDetailVO(
                template.getId(), template.getName(), template.getSlug(), template.getSummary(),
                template.getDescription(), template.getCategory(), template.getTransport(),
                template.getCommand(), argsOf(template.getArgsJson()), template.getUrl(),
                paramsOf(template), timeoutOf(template.getTimeoutMs()),
                template.getVersion(), intOf(template.getInstallCount()),
                ratingAvg(template), intOf(template.getRatingCount()), myScore,
                server != null, server == null ? null : server.getId(),
                server == null ? null : server.getTemplateVersion(),
                upgradeAvailable(template, server), Boolean.TRUE.equals(template.getEnabled()),
                template.getReviewStatus(), template.getReviewComment(),
                nullableEpoch(template.getReviewedAt()), template.getCreatedBy(),
                epoch(template.getCreatedAt()), epoch(template.getUpdatedAt()), versions);
    }

    /**
     * 一键安装：模板默认配置 + 用户覆盖参数，创建服务实例并绑定来源模板。
     */
    public McpInstallResultVO install(AuthPrincipal principal, String templateId,
                                      InstallTemplateRequest request) {
        accessService.requireAdmin(principal);
        McpTemplate template = requireTemplate(templateId);
        if (installedServer(templateId) != null) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_INSTALLED);
        }
        Map<String, String> env = mergeInstallParams(template.getParamsJson(), request == null ? null : request.env());
        Map<String, String> headers = mergeInstallParams(template.getParamsJson(),
                request == null ? null : request.headers());
        requireParams(template, env, headers);

        String name = request != null && StringUtils.hasText(request.name())
                ? request.name().trim() : template.getName();
        String slug = request != null && StringUtils.hasText(request.slug())
                ? request.slug().trim() : template.getSlug();
        boolean enabled = request == null || request.enabled() == null || request.enabled();

        McpServerVO created = serverService.create(principal, new CreateMcpServerRequest(
                name, slug, template.getTransport(), template.getCommand(), argsOf(template.getArgsJson()),
                env, template.getUrl(), headers, timeoutOf(template.getTimeoutMs()), enabled));

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        McpServer server = serverMapper.selectById(created.id());
        if (server != null) {
            server.setTemplateId(template.getId());
            server.setTemplateVersion(template.getVersion());
            server.setUpdatedAt(now);
            serverMapper.updateById(server);
        }
        template.setInstallCount(intOf(template.getInstallCount()) + 1);
        template.setUpdatedAt(now);
        templateMapper.updateById(template);

        auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_INSTALL,
                "mcp_template", template.getId(),
                Map.of("serverId", created.id(), "slug", slug, "version", template.getVersion()), true);
        log.info("MCP 模板安装 admin={} templateId={} serverId={} version={}",
                principal.userId(), template.getId(), created.id(), template.getVersion());
        return new McpInstallResultVO(created.id(), name, slug, template.getVersion(),
                created.tools().size(), created.healthStatus());
    }

    /**
     * 卸载：删除由该模板安装的服务实例，并回退安装计数。
     */
    public void uninstall(AuthPrincipal principal, String templateId) {
        accessService.requireAdmin(principal);
        McpTemplate template = requireTemplate(templateId);
        McpServer server = installedServer(templateId);
        if (server == null) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_NOT_INSTALLED);
        }
        serverService.delete(principal, server.getId());
        template.setInstallCount(Math.max(0, intOf(template.getInstallCount()) - 1));
        template.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        templateMapper.updateById(template);
        auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_UNINSTALL,
                "mcp_template", templateId, Map.of("serverId", server.getId()), true);
        log.info("MCP 模板卸载 admin={} templateId={} serverId={}",
                principal.userId(), templateId, server.getId());
    }

    /**
     * 升级：以模板当前版本覆盖 transport/command/args/url/timeout，
     * 环境变量与请求头保留用户已填写值，仅补全新参数默认值。
     */
    public McpUpgradeResultVO upgrade(AuthPrincipal principal, String templateId) {
        accessService.requireAdmin(principal);
        McpTemplate template = requireTemplate(templateId);
        McpServer server = installedServer(templateId);
        if (server == null) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_NOT_INSTALLED);
        }
        String fromVersion = server.getTemplateVersion();
        if (Objects.equals(fromVersion, template.getVersion())) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_UP_TO_DATE);
        }
        Map<String, String> env = mergeUpgradeParams(template.getParamsJson(), server.getEnvJson());
        Map<String, String> headers = mergeUpgradeParams(template.getParamsJson(), server.getHeadersJson());
        requireParams(template, env, headers);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        server.setTransport(template.getTransport());
        server.setCommand(template.getCommand());
        server.setArgsJson(argsOf(template.getArgsJson()));
        server.setUrl(template.getUrl());
        server.setEnvJson(env);
        server.setHeadersJson(headers);
        server.setTimeoutMs(timeoutOf(template.getTimeoutMs()));
        server.setTemplateVersion(template.getVersion());
        server.setUpdatedAt(now);
        McpPolicy.validateConfig(server.getTransport(), server.getCommand(), server.getUrl());
        serverMapper.updateById(server);

        boolean synced = true;
        try {
            serverService.sync(principal, server.getId());
        } catch (BusinessException ex) {
            if (ex.getErrorCode() != ErrorCode.MCP_UNAVAILABLE) {
                throw ex;
            }
            synced = false;
            log.warn("MCP 模板升级后同步失败 templateId={} serverId={}", templateId, server.getId());
        }
        McpServer latest = serverMapper.selectById(server.getId());
        McpServer effective = latest == null ? server : latest;
        auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_UPGRADE,
                "mcp_template", templateId,
                Map.of("serverId", server.getId(), "fromVersion", fromVersion == null ? "" : fromVersion,
                        "toVersion", template.getVersion(), "synced", synced), synced);
        log.info("MCP 模板升级 admin={} templateId={} serverId={} {} -> {} synced={}",
                principal.userId(), templateId, server.getId(), fromVersion, template.getVersion(), synced);
        return new McpUpgradeResultVO(server.getId(), fromVersion, template.getVersion(),
                serverService.catalogOf(effective).size(), synced,
                effective.getHealthStatus() == null ? McpServer.UNKNOWN : effective.getHealthStatus());
    }

    /**
     * 新增模板：管理员提交即审核通过并按请求上架；普通用户提交进入待审核队列，
     * 审核通过后才对市场可见（enabled 对普通用户强制为 true，上下架由管理员控制）。
     */
    public McpTemplateDetailVO createTemplate(AuthPrincipal principal, CreateMcpTemplateRequest request) {
        boolean admin = accessService.isAdmin(principal.role());
        String slug = request.slug().trim();
        requireTemplateSlugAvailable(slug, null);
        McpPolicy.validateConfig(request.transport(), request.command(), request.url());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        McpTemplate template = new McpTemplate();
        template.setId(Ulid.generate());
        template.setName(request.name().trim());
        template.setSlug(slug);
        template.setSummary(request.summary() == null ? "" : request.summary().trim());
        template.setDescription(request.description() == null ? "" : request.description().trim());
        template.setCategory(StringUtils.hasText(request.category()) ? request.category().trim() : DEFAULT_CATEGORY);
        template.setTransport(request.transport());
        template.setCommand(trimToNull(request.command()));
        template.setArgsJson(argsOf(request.args()));
        template.setUrl(trimToNull(request.url()));
        template.setParamsJson(TemplateParams.of(request.params()));
        template.setTimeoutMs(timeoutOf(request.timeoutMs()));
        template.setVersion(request.version().trim());
        template.setInstallCount(0);
        template.setRatingSum(0);
        template.setRatingCount(0);
        template.setEnabled(admin ? (request.enabled() == null || request.enabled()) : Boolean.TRUE);
        template.setReviewStatus(admin ? McpTemplate.REVIEW_APPROVED : McpTemplate.REVIEW_PENDING);
        template.setReviewedBy(admin ? principal.userId() : null);
        template.setReviewedAt(admin ? now : null);
        template.setCreatedBy(principal.userId());
        template.setCreatedAt(now);
        template.setUpdatedAt(now);
        template.setDeleted(0);
        try {
            templateMapper.insert(template);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模板 slug 已被占用");
        }
        insertVersion(template, StringUtils.hasText(request.changelog())
                ? request.changelog().trim() : DEFAULT_CHANGELOG, principal.userId(), now);

        if (admin) {
            auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_CREATE,
                    "mcp_template", template.getId(),
                    Map.of("name", template.getName(), "slug", slug, "version", template.getVersion()), true);
        } else {
            auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_SUBMIT,
                    "mcp_template", template.getId(),
                    Map.of("name", template.getName(), "slug", slug, "version", template.getVersion()), true);
            notifyAdminsTemplateSubmitted(principal, template);
        }
        log.info("MCP 模板提交 user={} admin={} templateId={} slug={}",
                principal.userId(), admin, template.getId(), slug);
        return detail(principal, template.getId());
    }

    /**
     * 更新模板元信息，不影响已安装实例的配置。
     * 管理员可改全部字段（含上下架）；提交者仅可改自己的 pending/rejected 模板元信息，
     * 保存后重新进入待审核队列。
     */
    public McpTemplateDetailVO updateTemplate(AuthPrincipal principal, String templateId,
                                              UpdateMcpTemplateRequest request) {
        McpTemplate template = requireTemplate(templateId);
        boolean admin = requireTemplateEditable(principal, template);
        if (StringUtils.hasText(request.name())) {
            template.setName(request.name().trim());
        }
        if (request.summary() != null) {
            template.setSummary(request.summary().trim());
        }
        if (request.description() != null) {
            template.setDescription(request.description().trim());
        }
        if (StringUtils.hasText(request.category())) {
            template.setCategory(request.category().trim());
        }
        if (admin && request.enabled() != null) {
            template.setEnabled(request.enabled());
        }
        boolean resubmit = false;
        if (!admin) {
            // 提交者编辑后重新送审，清空上一次审核结论
            resubmit = !McpTemplate.REVIEW_PENDING.equals(template.getReviewStatus());
            template.setReviewStatus(McpTemplate.REVIEW_PENDING);
            template.setReviewComment(null);
            template.setReviewedBy(null);
            template.setReviewedAt(null);
        }
        template.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        templateMapper.updateById(template);
        auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_UPDATE,
                "mcp_template", templateId,
                Map.of("name", template.getName(), "enabled", Boolean.TRUE.equals(template.getEnabled())), true);
        if (resubmit) {
            notifyAdminsTemplateSubmitted(principal, template);
        }
        return detail(principal, templateId);
    }

    /**
     * 发布新版本：写入版本历史并切换模板当前配置，已安装实例在升级后才生效。
     * 提交者可对自己的 pending/rejected 模板发版修正配置，发版即重新送审。
     */
    public McpTemplateDetailVO publishVersion(AuthPrincipal principal, String templateId,
                                              PublishTemplateVersionRequest request) {
        McpTemplate template = requireTemplate(templateId);
        boolean admin = requireTemplateEditable(principal, template);
        String version = request.version().trim();
        Long exists = versionMapper.selectCount(Wrappers.<McpTemplateVersion>lambdaQuery()
                .eq(McpTemplateVersion::getTemplateId, templateId)
                .eq(McpTemplateVersion::getVersion, version));
        if (exists != null && exists > 0) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_VERSION_EXISTS);
        }
        McpPolicy.validateConfig(request.transport(), request.command(), request.url());

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        template.setVersion(version);
        template.setTransport(request.transport());
        template.setCommand(trimToNull(request.command()));
        template.setArgsJson(argsOf(request.args()));
        template.setUrl(trimToNull(request.url()));
        template.setParamsJson(TemplateParams.of(request.params()));
        template.setTimeoutMs(timeoutOf(request.timeoutMs()));
        if (!admin) {
            // 提交者发版修正配置后重新送审
            template.setReviewStatus(McpTemplate.REVIEW_PENDING);
            template.setReviewComment(null);
            template.setReviewedBy(null);
            template.setReviewedAt(null);
        } else if (!McpTemplate.REVIEW_APPROVED.equals(template.getReviewStatus())) {
            // 管理员发版视为已审
            template.setReviewStatus(McpTemplate.REVIEW_APPROVED);
            template.setReviewedBy(principal.userId());
            template.setReviewedAt(now);
        }
        template.setUpdatedAt(now);
        templateMapper.updateById(template);
        insertVersion(template, request.changelog() == null ? "" : request.changelog().trim(),
                principal.userId(), now);

        if (admin) {
            auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_PUBLISH,
                    "mcp_template", templateId, Map.of("version", version), true);
        } else {
            auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_SUBMIT,
                    "mcp_template", templateId, Map.of("version", version), true);
            notifyAdminsTemplateSubmitted(principal, template);
        }
        log.info("MCP 模板发布 user={} admin={} templateId={} version={}",
                principal.userId(), admin, templateId, version);
        return detail(principal, templateId);
    }

    /**
     * 评分：同一用户覆盖旧评分，均分与人数实时回写模板。
     */
    public McpRatingVO rate(AuthPrincipal principal, String templateId, RateTemplateRequest request) {
        McpTemplate template = requireTemplate(templateId);
        int score = request.score();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        McpTemplateRating existing = ratingMapper.selectOne(Wrappers.<McpTemplateRating>lambdaQuery()
                .eq(McpTemplateRating::getTemplateId, templateId)
                .eq(McpTemplateRating::getUserId, principal.userId()));
        if (existing == null) {
            McpTemplateRating rating = new McpTemplateRating();
            rating.setId(Ulid.generate());
            rating.setTemplateId(templateId);
            rating.setUserId(principal.userId());
            rating.setScore(score);
            rating.setCreatedAt(now);
            rating.setUpdatedAt(now);
            ratingMapper.insert(rating);
        } else {
            existing.setScore(score);
            existing.setUpdatedAt(now);
            ratingMapper.updateById(existing);
        }
        List<McpTemplateRating> all = ratingMapper.selectList(Wrappers.<McpTemplateRating>lambdaQuery()
                .eq(McpTemplateRating::getTemplateId, templateId));
        int sum = all.stream().mapToInt(item -> item.getScore() == null ? 0 : item.getScore()).sum();
        template.setRatingSum(sum);
        template.setRatingCount(all.size());
        template.setUpdatedAt(now);
        templateMapper.updateById(template);
        return new McpRatingVO(templateId, avg(sum, all.size()), all.size(), score);
    }

    /**
     * 我的提交：当前用户提交的全部模板（含各审核状态），分页返回。
     */
    public PageResult<McpTemplateVO> myTemplates(AuthPrincipal principal, int page, int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);
        var query = Wrappers.<McpTemplate>lambdaQuery()
                .eq(McpTemplate::getCreatedBy, principal.userId());
        long total = templateMapper.selectCount(query);
        List<McpTemplate> templates = templateMapper.selectList(query
                .orderByDesc(McpTemplate::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        Map<String, McpServer> installed = installedByTemplate();
        List<McpTemplateVO> items = templates.stream()
                .map(template -> toVo(template, installed.get(template.getId()), null))
                .toList();
        return new PageResult<>(items, total, currentPage, pageSize);
    }

    /**
     * 审核模板提交：条件更新防并发双审，通过/驳回后通知提交者。
     */
    public McpTemplateDetailVO reviewTemplate(AuthPrincipal principal, String templateId,
                                              ReviewMcpTemplateRequest request) {
        accessService.requireAdmin(principal);
        boolean approve = "approve".equals(request.action());
        if (!approve && !StringUtils.hasText(request.comment())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "驳回模板需填写意见");
        }
        McpTemplate template = requireTemplate(templateId);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = templateMapper.update(null, Wrappers.<McpTemplate>lambdaUpdate()
                .set(McpTemplate::getReviewStatus, approve
                        ? McpTemplate.REVIEW_APPROVED : McpTemplate.REVIEW_REJECTED)
                .set(McpTemplate::getReviewComment, approve ? null : request.comment().trim())
                .set(McpTemplate::getReviewedBy, principal.userId())
                .set(McpTemplate::getReviewedAt, now)
                .set(McpTemplate::getUpdatedAt, now)
                .eq(McpTemplate::getId, templateId)
                .eq(McpTemplate::getReviewStatus, McpTemplate.REVIEW_PENDING));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_REVIEW_STATE_INVALID);
        }

        if (StringUtils.hasText(template.getCreatedBy())) {
            if (approve) {
                notificationService.notify(template.getCreatedBy(), Notification.TYPE_TOOL,
                        Notification.LEVEL_SUCCESS, "模板审核通过",
                        "你的模板「" + template.getName() + "」已审核通过并上架服务市场。", "/tools");
            } else {
                notificationService.notify(template.getCreatedBy(), Notification.TYPE_TOOL,
                        Notification.LEVEL_WARNING, "模板审核被驳回",
                        "你的模板「" + template.getName() + "」被驳回：" + request.comment().trim()
                                + "，可编辑后重新提交。", "/tools");
            }
        }
        auditLogService.record(principal.userId(), AuditLog.ACTION_TEMPLATE_REVIEW,
                "mcp_template", templateId,
                Map.of("action", request.action(), "name", template.getName(),
                        "comment", request.comment() == null ? "" : request.comment().trim()), true);
        log.info("MCP 模板审核 admin={} templateId={} action={}", principal.userId(), templateId, request.action());
        return detail(principal, templateId);
    }

    /**
     * 使用排行：按工具调用次数、安装次数、评分依次排序。
     */
    public McpMarketRankingVO ranking(AuthPrincipal principal, Integer limit) {
        int size = limit == null ? 10 : Math.min(Math.max(limit, 1), MAX_RANKING);
        List<McpTemplate> templates = templateMapper.selectList(Wrappers.<McpTemplate>lambdaQuery()
                .eq(McpTemplate::getEnabled, true)
                .eq(McpTemplate::getReviewStatus, McpTemplate.REVIEW_APPROVED));
        Map<String, McpServer> installed = installedByTemplate();
        List<McpMarketRankingVO.Item> items = new ArrayList<>();
        for (McpTemplate template : templates) {
            McpServer server = installed.get(template.getId());
            long callCount = server == null ? 0L : callCount(server.getId());
            items.add(new McpMarketRankingVO.Item(template.getId(), template.getName(), template.getSlug(),
                    template.getCategory(), callCount, intOf(template.getInstallCount()),
                    ratingAvg(template), intOf(template.getRatingCount())));
        }
        items.sort(Comparator.comparingLong(McpMarketRankingVO.Item::callCount).reversed()
                .thenComparing(Comparator.comparingInt(McpMarketRankingVO.Item::installCount).reversed())
                .thenComparing(Comparator.comparingDouble(McpMarketRankingVO.Item::ratingAvg).reversed()));
        List<McpMarketRankingVO.Item> limited = items.size() > size ? items.subList(0, size) : items;
        return new McpMarketRankingVO(List.copyOf(limited));
    }

    private McpTemplate requireTemplate(String templateId) {
        McpTemplate template = templateMapper.selectById(templateId);
        if (template == null) {
            throw new BusinessException(ErrorCode.MCP_TEMPLATE_NOT_FOUND);
        }
        return template;
    }

    private void requireTemplateSlugAvailable(String slug, String excludeId) {
        Long count = templateMapper.selectCount(Wrappers.<McpTemplate>lambdaQuery()
                .eq(McpTemplate::getSlug, slug)
                .ne(excludeId != null, McpTemplate::getId, excludeId));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模板 slug 已被占用");
        }
    }

    /**
     * 模板编辑权限：管理员可编辑任意模板；提交者仅可编辑自己的 pending/rejected 模板。
     *
     * @return 是否管理员
     */
    private boolean requireTemplateEditable(AuthPrincipal principal, McpTemplate template) {
        boolean admin = accessService.isAdmin(principal.role());
        if (admin) {
            return true;
        }
        boolean owner = principal.userId().equals(template.getCreatedBy());
        boolean editable = McpTemplate.REVIEW_PENDING.equals(template.getReviewStatus())
                || McpTemplate.REVIEW_REJECTED.equals(template.getReviewStatus());
        if (!owner || !editable) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return false;
    }

    /**
     * 普通用户提交/重新提交模板后，通知全部管理员前往审核。
     */
    private void notifyAdminsTemplateSubmitted(AuthPrincipal principal, McpTemplate template) {
        User submitter = userMapper.selectById(principal.userId());
        String label = submitter == null ? principal.userId()
                : (StringUtils.hasText(submitter.getNickname()) ? submitter.getNickname() : submitter.getUsername())
                        + "（" + submitter.getUsername() + "）";
        for (String adminId : userService.adminUserIds()) {
            notificationService.notify(adminId, Notification.TYPE_TOOL, Notification.LEVEL_INFO,
                    "新模板提交审核",
                    label + "提交了模板「" + template.getName() + "」（slug: " + template.getSlug()
                            + "），请前往服务市场审核。", "/tools");
        }
    }

    private McpServer installedServer(String templateId) {
        List<McpServer> servers = serverMapper.selectList(Wrappers.<McpServer>lambdaQuery()
                .eq(McpServer::getTemplateId, templateId)
                .orderByDesc(McpServer::getCreatedAt));
        return servers.isEmpty() ? null : servers.get(0);
    }

    private Map<String, McpServer> installedByTemplate() {
        List<McpServer> servers = serverMapper.selectList(Wrappers.<McpServer>lambdaQuery()
                .isNotNull(McpServer::getTemplateId)
                .orderByDesc(McpServer::getCreatedAt));
        Map<String, McpServer> map = new LinkedHashMap<>();
        for (McpServer server : servers) {
            map.putIfAbsent(server.getTemplateId(), server);
        }
        return map;
    }

    private long callCount(String serverId) {
        Long count = callLogMapper.selectCount(Wrappers.<ToolCallLog>lambdaQuery()
                .eq(ToolCallLog::getServerId, serverId));
        return count == null ? 0L : count;
    }

    private Map<String, Integer> myScores(String userId, List<String> templateIds) {
        if (templateIds.isEmpty()) {
            return Map.of();
        }
        List<McpTemplateRating> ratings = ratingMapper.selectList(Wrappers.<McpTemplateRating>lambdaQuery()
                .eq(McpTemplateRating::getUserId, userId)
                .in(McpTemplateRating::getTemplateId, templateIds));
        Map<String, Integer> map = new LinkedHashMap<>();
        ratings.forEach(rating -> map.put(rating.getTemplateId(), rating.getScore()));
        return map;
    }

    private Integer myScore(String templateId, String userId) {
        McpTemplateRating rating = ratingMapper.selectOne(Wrappers.<McpTemplateRating>lambdaQuery()
                .eq(McpTemplateRating::getTemplateId, templateId)
                .eq(McpTemplateRating::getUserId, userId));
        return rating == null ? null : rating.getScore();
    }

    /**
     * 安装参数合并：用户输入优先，其次参数默认值；按 target 分流到 env/header。
     */
    private Map<String, String> mergeInstallParams(TemplateParams params, Map<String, String> incoming) {
        Map<String, String> result = new LinkedHashMap<>();
        if (incoming != null) {
            result.putAll(incoming);
        }
        for (TemplateParam param : paramsOf(params).safeParams()) {
            if (!result.containsKey(param.key()) && StringUtils.hasText(param.defaultValue())) {
                result.put(param.key(), param.defaultValue());
            }
        }
        return result;
    }

    /**
     * 升级参数合并：保留用户当前值，仅为缺失参数补默认值。
     */
    private Map<String, String> mergeUpgradeParams(TemplateParams params, Map<String, String> current) {
        Map<String, String> result = new LinkedHashMap<>(current == null ? Map.of() : current);
        for (TemplateParam param : paramsOf(params).safeParams()) {
            if (!result.containsKey(param.key()) && StringUtils.hasText(param.defaultValue())) {
                result.put(param.key(), param.defaultValue());
            }
        }
        return result;
    }

    /**
     * 必填校验：只检查 target 对应的 env 或 header 是否已填写。
     */
    private void requireParams(McpTemplate template, Map<String, String> env, Map<String, String> headers) {
        List<String> missing = new ArrayList<>();
        for (TemplateParam param : paramsOf(template.getParamsJson()).safeParams()) {
            if (!param.required()) {
                continue;
            }
            Map<String, String> bucket = param.isHeader() ? headers : env;
            if (!StringUtils.hasText(bucket.get(param.key()))) {
                missing.add(StringUtils.hasText(param.label()) ? param.label() : param.key());
            }
        }
        if (!missing.isEmpty()) {
            throw new BusinessException(ErrorCode.MCP_CONFIG_INVALID,
                    "缺少必填参数：" + String.join("、", missing));
        }
    }

    private void insertVersion(McpTemplate template, String changelog, String actorId, LocalDateTime now) {
        McpTemplateVersion version = new McpTemplateVersion();
        version.setId(Ulid.generate());
        version.setTemplateId(template.getId());
        version.setVersion(template.getVersion());
        version.setTransport(template.getTransport());
        version.setCommand(template.getCommand());
        version.setArgsJson(argsOf(template.getArgsJson()));
        version.setUrl(template.getUrl());
        version.setParamsJson(paramsOf(template.getParamsJson()));
        version.setTimeoutMs(timeoutOf(template.getTimeoutMs()));
        version.setChangelog(changelog == null ? "" : changelog);
        version.setCreatedBy(actorId);
        version.setCreatedAt(now);
        versionMapper.insert(version);
    }

    private McpTemplateVO toVo(McpTemplate template, McpServer server, Integer myScore) {
        return new McpTemplateVO(
                template.getId(), template.getName(), template.getSlug(), template.getSummary(),
                template.getDescription(), template.getCategory(), template.getTransport(),
                template.getVersion(), intOf(template.getInstallCount()), ratingAvg(template),
                intOf(template.getRatingCount()), myScore, server != null,
                server == null ? null : server.getId(),
                server == null ? null : server.getTemplateVersion(),
                upgradeAvailable(template, server), Boolean.TRUE.equals(template.getEnabled()),
                template.getReviewStatus(), template.getReviewComment(),
                nullableEpoch(template.getReviewedAt()), template.getCreatedBy(),
                epoch(template.getCreatedAt()), epoch(template.getUpdatedAt()));
    }

    private McpTemplateVersionVO toVersionVo(McpTemplateVersion version) {
        return new McpTemplateVersionVO(version.getVersion(), version.getTransport(),
                version.getCommand(), argsOf(version.getArgsJson()), version.getUrl(),
                paramsOf(version.getParamsJson()).safeParams(), timeoutOf(version.getTimeoutMs()),
                version.getChangelog(), epoch(version.getCreatedAt()));
    }

    private static boolean upgradeAvailable(McpTemplate template, McpServer server) {
        return server != null && !Objects.equals(template.getVersion(), server.getTemplateVersion());
    }

    private static double ratingAvg(McpTemplate template) {
        return avg(intOf(template.getRatingSum()), intOf(template.getRatingCount()));
    }

    private static double avg(int sum, int count) {
        if (count <= 0) {
            return 0;
        }
        return Math.round(sum * 10.0 / count) / 10.0;
    }

    private static List<String> argsOf(List<String> args) {
        return args == null ? List.of() : args;
    }

    private static TemplateParams paramsOf(TemplateParams params) {
        return params == null ? TemplateParams.of(List.of()) : params;
    }

    private static List<TemplateParam> paramsOf(McpTemplate template) {
        return paramsOf(template.getParamsJson()).safeParams();
    }

    private static int timeoutOf(Integer timeoutMs) {
        return timeoutMs == null ? DEFAULT_TIMEOUT_MS : timeoutMs;
    }

    private static int intOf(Integer value) {
        return value == null ? 0 : value;
    }

    private static long epoch(LocalDateTime time) {
        return time == null ? 0L : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static Long nullableEpoch(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
