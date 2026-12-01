package com.agenthub.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * 应用配置，前缀 {@code agenthub}，全部支持环境变量覆盖（见 application.yml）。
 */
@ConfigurationProperties(prefix = "agenthub")
public record AppProperties(App app, Auth auth, Jwt jwt, Admin admin, Limits limits, Cors cors, Agent agent,
                            Storage storage, RateLimit rateLimit, Models models, Links links) {

    public record App(String name, String version) {
    }

    /**
     * 生态外链配置。通过 /system/config 下发给前端，避免把生产地址烘焙进 JS。
     * 生产只需改环境变量并重启后端，前端无需重新构建。
     */
    public record Links(String portalUrl, String ssoUrl) {
    }

    /**
     * @param accessTokenTtl       Access Token 有效期，契约默认 15 分钟
     * @param refreshTokenTtl      Refresh Token 有效期（记住我），契约默认 7 天
     * @param refreshTokenTtlShort Refresh Token 有效期（未记住我），契约默认 1 天
     * @param refreshTokenAbsoluteTtl 会话绝对上限，持续活跃也必须重新认证
     * @param maxLoginFailures     连续失败阈值，达到后锁定
     * @param lockDuration         锁定时长
     */
    public record Auth(
            boolean selfRegistrationEnabled,
            Duration accessTokenTtl,
            Duration refreshTokenTtl,
            Duration refreshTokenTtlShort,
            Duration refreshTokenAbsoluteTtl,
            int maxLoginFailures,
            Duration lockDuration) {
    }

    public record Jwt(String issuer, String secret) {
    }

    public record Admin(String username, String email, String password, String nickname) {
    }

    public record Limits(
            int dailyTokenQuota,
            int maxUploadMb,
            List<String> allowedFileTypes,
            boolean memoryDefaultEnabled) {
    }

    /**
     * 跨域来源配置。使用「来源模式」而非精确来源，便于手机通过局域网 IP 直连开发服务器时放行。
     *
     * @param allowedOriginPatterns 形如 {@code http://192.168.*:[*]}，端口用 {@code [*]} 通配
     */
    public record Cors(List<String> allowedOriginPatterns) {
    }

    /**
     * 智能面连接配置。{@code mockEnabled} 为 true 时使用内置模拟流，便于 Python 智能面就绪前联调。
     *
     * @param baseUrl        Python 智能面地址，内部调用 {@code POST /internal/v1/chat/stream}
     * @param internalToken  内部鉴权头 {@code X-Internal-Token}
     * @param model          事件中展示的模型名
     * @param streamTimeout  SSE 总超时，0 表示不限制（仅受 token 配额约束）
     * @param heartbeat      心跳间隔，契约默认 15 秒
     * @param toolTimeout    单次工具调用超时，契约 05 §15.3 默认 10 秒
     * @param routeEnabled   是否启用智能面意图路由；关闭时使用本地规则兜底
     * @param routeTimeout   路由分类请求超时，Python 侧硬超时 2s，Java 略大于该值
     * @param ragEnabled     是否启用智能面真实召回与向量入库；关闭时走本地关键词模拟
     * @param ragTimeout     召回调试请求超时，契约 I-07 为 15s
     * @param ragIndexTimeout 入库索引超时；长文档需批量嵌入，默认放宽到 10 分钟
     * @param ocrEnabled     PDF 文本层过稀时是否回退智能面 OCR
     * @param ocrTimeout     OCR 请求超时，按页数线性放大
     * @param ocrMinTextChars 平均每页有效字符低于该值视为扫描件
     * @param context        上下文预算与摘要压缩参数，见 05 §15.3
     * @param health         智能面健康探测与熔断，见 05 §13.10 与 04 §12.2
     * @param promptInvalidateTimeout I-23 Prompt 缓存失效请求超时，契约 3 秒
     * @param mcp            MCP 服务同步与工具试用超时，见 05 §13.6
     * @param memory         长期记忆抽取参数，见 05 §13.5 I-09
     * @param modelRouting   按任务复杂度选择模型档位，见 04 §3.10
     */
    public record Agent(
            boolean mockEnabled,
            String baseUrl,
            String internalToken,
            String model,
            Duration streamTimeout,
            Duration heartbeat,
            Duration toolTimeout,
            boolean routeEnabled,
            Duration routeTimeout,
            boolean ragEnabled,
            Duration ragTimeout,
            Duration ragIndexTimeout,
            boolean ocrEnabled,
            Duration ocrTimeout,
            int ocrMinTextChars,
            Context context,
            Health health,
            Duration promptInvalidateTimeout,
            Mcp mcp,
            Memory memory,
            ModelRouting modelRouting) {

        /**
         * @param budgetTokens   上下文预算，超预算时摘要并截断
         * @param recentRounds   摘要后仍保留的最近轮次
         * @param triggerTokens  触发摘要的 token 阈值
         * @param summaryMaxTokens 摘要上限
         * @param summaryEnabled 是否启用 Python I-08 真实摘要；关闭或 Mock 模式时使用本地拼接式摘要
         * @param summaryTimeout I-08 摘要请求超时，契约 05 §13.5 为 30 秒
         */
        public record Context(int budgetTokens, int recentRounds, int triggerTokens, int summaryMaxTokens,
                              boolean summaryEnabled, Duration summaryTimeout) {

            public static final Context DEFAULT = new Context(8000, 6, 2800, 500, false,
                    Duration.ofSeconds(30));
        }

        /**
         * @param enabled         是否启用定时健康探测；Mock 模式下不探测
         * @param interval        I-22 探测间隔，契约 30 秒
         * @param timeout         I-22 请求超时，契约 2 秒
         * @param breakerFailures 连续 down 次数达到后打开熔断，契约 3 次
         * @param breakerOpen     熔断打开时长，到期后由下一次探测半开恢复
         */
        public record Health(boolean enabled, Duration interval, Duration timeout,
                             int breakerFailures, Duration breakerOpen) {

            public static final Health DEFAULT = new Health(true, Duration.ofSeconds(30),
                    Duration.ofSeconds(2), 3, Duration.ofSeconds(30));
        }

        /**
         * @param syncTimeout I-13 同步工具请求超时，契约 15 秒
         * @param callTimeout I-14 工具试用请求超时，契约 15 秒
         */
        public record Mcp(Duration syncTimeout, Duration callTimeout) {

            public static final Mcp DEFAULT = new Mcp(Duration.ofSeconds(15), Duration.ofSeconds(15));
        }

        /**
         * @param extractEnabled 是否启用 Python I-09 真实记忆抽取；关闭或 Mock 模式时使用本地规则
         * @param extractTimeout I-09 抽取请求超时，契约 05 §13.5 为 30 秒
         * @param manageEnabled  是否启用 Python I-10/I-11 真实删除与清空；关闭或 Mock 模式时仅软删除
         */
        public record Memory(boolean extractEnabled, Duration extractTimeout, boolean manageEnabled) {

            public static final Memory DEFAULT = new Memory(false, Duration.ofSeconds(30), false);
        }

        /**
         * 模型路由配置，见 docs/04 §3.10。
         *
         * @param enabled            总开关；关闭时沿用 {@code agenthub.agent.model}
         * @param economyModel       经济档模型，快路径与低复杂度深度请求使用
         * @param qualityModel       质量档模型，高复杂度深度请求使用
         * @param qualityMinScore    复杂度达到该分值才切质量档（0~100）
         * @param longContentChars   正文达到该字符数计为长文本
         * @param qualitySupportsTools 质量档是否支持工具调用；不支持时含工具的请求仍走经济档
         */
        public record ModelRouting(
                boolean enabled,
                String economyModel,
                String qualityModel,
                int qualityMinScore,
                int longContentChars,
                boolean qualitySupportsTools) {

            public static final ModelRouting DEFAULT = new ModelRouting(false, "deepseek-chat",
                    "deepseek-reasoner", 60, 200, false);
        }
    }

    /**
     * @param type 存储实现：{@code local} 本地磁盘 / {@code minio} 对象存储
     * @param root 本地磁盘根目录，{@code type=local} 时生效
     * @param minio MinIO 连接配置，{@code type=minio} 时生效
     */
    public record Storage(String type, String root, Minio minio) {

        /**
         * @param endpoint  S3 访问地址，例如 {@code http://localhost:9005}
         * @param accessKey 访问凭证用户名
         * @param secretKey 访问凭证密码
         * @param bucket    存储桶名称，不存在时首次写入自动创建
         */
        public record Minio(String endpoint, String accessKey, String secretKey, String bucket) {
        }
    }

    /**
     * 全局限流阈值，窗口统一为 60 秒，契约见 05 §10.5。
     *
     * <p>{@code auth} 同时作用于 IP 与账号两个维度；{@code debug} 仅作为文档口径，
     * 检索调试接口由 {@code DebugRateLimiter} 独立计数，避免双重限流。</p>
     */
    public record RateLimit(
            boolean enabled,
            int auth,
            int read,
            int write,
            int chat,
            int upload,
            int debug,
            int eval,
            int admin) {

        public static final RateLimit DEFAULT = new RateLimit(true, 10, 120, 60, 30, 10, 10, 5, 60);
    }

    /**
     * 模型配置。官方模型以配置文件为唯一来源，启动时同步进库，网页端只读。
     *
     * @param official 内置官方模型清单
     */
    public record Models(List<OfficialModel> official) {
    }

    /**
     * 内置官方模型，由 {@code agenthub.models.official} 定义。
     *
     * @param id        稳定标识；为空时按模型名派生 {@code builtin.<modelName>}
     * @param name      展示名称
     * @param modelName 上游模型名，直接透传给 OpenAI 兼容接口
     * @param baseUrl   OpenAI 兼容接口地址，需以 http(s):// 开头
     * @param apiKey    API Key，建议通过环境变量覆盖；为空时该模型自动停用
     * @param enabled   是否启用，缺省为启用
     */
    public record OfficialModel(String id, String name, String modelName, String baseUrl,
                                String apiKey, Boolean enabled) {
    }
}
