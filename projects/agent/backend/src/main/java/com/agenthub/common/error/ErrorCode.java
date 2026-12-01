package com.agenthub.common.error;

import org.springframework.http.HttpStatus;

/**
 * 业务错误码，编码与 HTTP 映射见 05 契约 §14。
 *
 * <p>编码段：10xxx 认证与账户。框架层错误（400/404/405）不带业务编码，
 * 直接使用 HTTP 状态码作为 {@code code}，与契约 §14.11 保持一致。</p>
 */
public enum ErrorCode {

    INVALID_CREDENTIALS(10001, "账号或密码不正确", HttpStatus.OK),
    UNAUTHORIZED(10002, "登录已过期，请重新登录", HttpStatus.UNAUTHORIZED),
    ACCOUNT_LOCKED(10003, "账号已锁定", HttpStatus.OK),
    FORBIDDEN(10004, "无权限访问该资源", HttpStatus.FORBIDDEN),
    ACCOUNT_DISABLED(10005, "账号已被禁用", HttpStatus.OK),
    REFRESH_TOKEN_INVALID(10006, "Refresh Token 无效或已使用", HttpStatus.UNAUTHORIZED),
    USER_EXISTS(10007, "用户名或邮箱已被占用", HttpStatus.OK),
    WEAK_PASSWORD(10008, "密码强度不足", HttpStatus.OK),
    REGISTRATION_CLOSED(10011, "自助注册已关闭", HttpStatus.OK),
    OLD_PASSWORD_INCORRECT(10012, "原密码不正确", HttpStatus.OK),
    TOKEN_TYPE_MISMATCH(10014, "令牌类型不匹配", HttpStatus.UNAUTHORIZED),
    RESET_TOKEN_INVALID(10015, "重置链接无效或已过期", HttpStatus.OK),
    ACCESS_TOKEN_INVALID(10016, "访问令牌无效或已过期", HttpStatus.UNAUTHORIZED),
    ACCESS_TOKEN_NOT_FOUND(10017, "访问令牌不存在或无权访问", HttpStatus.OK),
    ACCESS_TOKEN_LIMIT(10018, "访问令牌数量超出限制", HttpStatus.OK),
    ACCESS_TOKEN_SCOPE_DENIED(10019, "访问令牌缺少所需权限", HttpStatus.FORBIDDEN),
    ACCESS_TOKEN_RATE_LIMITED(10020, "访问令牌请求过于频繁", HttpStatus.TOO_MANY_REQUESTS),
    ACCESS_TOKEN_IP_DENIED(10021, "访问令牌不允许从当前 IP 访问", HttpStatus.FORBIDDEN),
    DECRYPT_FAILED(10022, "数据解密失败，请刷新页面重试", HttpStatus.OK),
    SESSION_SUPERSEDED(10023, "您的账号已在其他设备登录", HttpStatus.UNAUTHORIZED),
    SESSION_CAP_EXCEEDED(10024, "登录有效期已达上限，请重新登录", HttpStatus.UNAUTHORIZED),
    LOGIN_CHALLENGE_INVALID(10025, "登录验证已失效，请返回重新登录", HttpStatus.OK),
    LOGIN_CODE_INVALID(10026, "验证码错误", HttpStatus.OK),
    LOGIN_CODE_EXHAUSTED(10027, "验证码错误次数过多，请返回重新登录", HttpStatus.OK),
    MAIL_SEND_FAILED(10028, "验证码邮件发送失败，请稍后重试；如持续失败请联系管理员检查邮箱配置", HttpStatus.OK),
    IDEMPOTENT_CONFLICT(10009, "重复请求与原请求体不一致", HttpStatus.CONFLICT),
    IDEMPOTENT_IN_PROGRESS(10010, "请求正在处理中，请稍后重试", HttpStatus.CONFLICT),

    CONVERSATION_NOT_FOUND(20004, "会话不存在或无权访问", HttpStatus.OK),
    TEXT_INVALID(20005, "文本内容为空或超出长度限制", HttpStatus.OK),
    PROMPT_TEMPLATE_INVALID(20006, "Prompt 模板变量非法", HttpStatus.OK),
    MESSAGE_STATE_INVALID(20007, "消息状态不允许该操作", HttpStatus.OK),
    MESSAGE_VERSION_NOT_FOUND(20008, "消息版本不存在", HttpStatus.OK),
    AGENT_EXECUTION_FAILED(20011, "智能面执行失败", HttpStatus.OK),
    MESSAGE_NOT_FOUND(20013, "消息不存在或无权访问", HttpStatus.OK),
    SHARE_NOT_FOUND(20016, "分享链接不存在或已失效", HttpStatus.OK),
    SHARE_LIMIT(20017, "会话分享数量超出限制", HttpStatus.OK),
    PROMPT_KEY_DUPLICATE(20018, "Prompt 模板键已存在", HttpStatus.OK),
    PROMPT_VERSION_NOT_FOUND(20020, "Prompt 版本不存在", HttpStatus.OK),
    PROMPT_ACTIVE_CANNOT_DELETE(20021, "生效中的版本不可删除，请先发布其他版本", HttpStatus.OK),
    PROMPT_ARCHIVED_CANNOT_DELETE(20022, "已归档版本不可删除，仅草稿版本可删除", HttpStatus.OK),
    ATTACHMENT_LIMIT(20010, "附件数量超出限制", HttpStatus.OK),
    RESOURCE_NOT_READY(30018, "资源尚未就绪", HttpStatus.OK),

    DOC_TYPE_UNSUPPORTED(30001, "文件类型不支持", HttpStatus.OK),
    DOC_TOO_LARGE(30002, "文件超过大小限制", HttpStatus.OK),
    DOC_PARSE_FAILED(30003, "文档解析失败", HttpStatus.OK),
    DOC_DUPLICATE(30004, "文件已存在", HttpStatus.OK),
    DOC_NOT_FOUND(30005, "文档不存在或无权访问", HttpStatus.OK),
    KB_NOT_FOUND(30006, "知识库不存在或无权访问", HttpStatus.OK),
    DOC_STATE_INVALID(30007, "文档状态不允许该操作", HttpStatus.OK),
    CHUNK_NOT_FOUND(30008, "切片不存在", HttpStatus.OK),
    KB_LIMIT(30009, "知识库数量超出限制", HttpStatus.OK),
    DOC_UPLOAD_LIMIT(30010, "单次上传文件数量超出限制", HttpStatus.OK),
    DOC_EMPTY(30011, "文档内容为空", HttpStatus.OK),
    EMBEDDING_FAILED(30013, "向量化失败", HttpStatus.OK),
    VECTOR_WRITE_FAILED(30014, "写入向量库失败", HttpStatus.OK),
    BM25_FAILED(30015, "BM25 索引构建失败", HttpStatus.OK),
    INDEX_REBUILDING(30019, "索引重建进行中", HttpStatus.OK),
    KB_NAME_DUPLICATE(30020, "知识库名称重复", HttpStatus.OK),
    RETRIEVAL_PARAM_INVALID(30026, "检索参数非法", HttpStatus.OK),
    RETRIEVAL_INVALID(30028, "检索请求非法", HttpStatus.OK),
    RETRY_LIMIT(30029, "重试次数超出上限", HttpStatus.OK),

    TOOL_TIMEOUT(40001, "工具调用超时", HttpStatus.OK),
    TOOL_UNAUTHORIZED(40002, "工具未授权", HttpStatus.FORBIDDEN),
    TOOL_URL_UNSAFE(40003, "工具地址不安全", HttpStatus.OK),
    TOOL_ARGS_INVALID(40004, "工具参数校验失败", HttpStatus.OK),
    MCP_UNAVAILABLE(40005, "MCP 服务不可用", HttpStatus.OK),
    TOOL_NOT_FOUND(40006, "工具不存在", HttpStatus.OK),
    TOOL_CALL_LIMIT(40007, "单轮工具调用次数超出限制", HttpStatus.OK),
    TOOL_EXEC_FAILED(40008, "工具执行失败", HttpStatus.OK),
    MCP_CONFIG_INVALID(40009, "MCP 配置无效", HttpStatus.OK),
    MCP_TEMPLATE_NOT_FOUND(40010, "MCP 模板不存在", HttpStatus.OK),
    MCP_TEMPLATE_INSTALLED(40011, "该模板已安装", HttpStatus.OK),
    MCP_TEMPLATE_NOT_INSTALLED(40012, "该模板尚未安装", HttpStatus.OK),
    MCP_TEMPLATE_VERSION_EXISTS(40013, "模板版本已存在", HttpStatus.OK),
    MCP_TEMPLATE_UP_TO_DATE(40014, "模板已是最新版本", HttpStatus.OK),
    TOOL_PERMISSION_REQUEST_PENDING(40015, "已有同工具的待处理申请", HttpStatus.OK),
    TOOL_PERMISSION_REQUEST_NOT_FOUND(40016, "权限申请不存在", HttpStatus.OK),
    TOOL_PERMISSION_REQUEST_DECIDED(40017, "该申请已被处理", HttpStatus.OK),
    MCP_TEMPLATE_REVIEW_STATE_INVALID(40018, "模板审核状态不允许此操作", HttpStatus.OK),

    MEMORY_SEARCH_FAILED(50001, "记忆检索失败", HttpStatus.OK),
    MEMORY_WRITE_FAILED(50002, "记忆写入失败", HttpStatus.OK),
    MEMORY_NOT_FOUND(50003, "记忆不存在或无权访问", HttpStatus.OK),
    MEMORY_DISABLED(50004, "长期记忆未开启", HttpStatus.OK),
    MEMORY_LIMIT(50005, "记忆条数超出限制", HttpStatus.OK),

    EVAL_JUDGE_FAILED(60001, "评分失败", HttpStatus.OK),
    EVAL_DATASET_EMPTY(60002, "评测数据集为空", HttpStatus.OK),
    EVAL_RUN_NOT_FOUND(60003, "评测运行不存在", HttpStatus.OK),
    EVAL_STATE_INVALID(60004, "评测状态不允许该操作", HttpStatus.OK),
    EVAL_CASE_NOT_FOUND(60005, "评测用例不存在或无权访问", HttpStatus.OK),
    EVAL_CASE_KEY_DUPLICATE(60006, "用例键重复", HttpStatus.OK),
    EVAL_CONFIG_INVALID(60007, "评测配置非法", HttpStatus.OK),
    EVAL_DATASET_RUNNING(60008, "数据集正在被运行", HttpStatus.OK),
    EVAL_IMPORT_INVALID(60009, "导入文件格式错误", HttpStatus.OK),
    EVAL_CONCURRENCY_LIMIT(60010, "评测并发超出限制", HttpStatus.TOO_MANY_REQUESTS),
    EVAL_RUN_TIMEOUT(60011, "评测运行超时", HttpStatus.OK),
    EVAL_DATASET_NOT_FOUND(60012, "评测数据集不存在或无权访问", HttpStatus.OK),

    WORKFLOW_NODE_FAILED(70001, "工作流节点执行失败", HttpStatus.OK),
    WORKFLOW_DAG_INVALID(70002, "DAG 校验失败", HttpStatus.OK),
    WORKFLOW_NOT_FOUND(70003, "工作流不存在或无权访问", HttpStatus.OK),
    WORKFLOW_NODE_NOT_FOUND(70004, "节点不存在", HttpStatus.OK),
    WORKFLOW_NODE_LIMIT(70005, "节点数量超出限制", HttpStatus.OK),
    WORKFLOW_RUN_NOT_FOUND(70006, "工作流运行不存在", HttpStatus.OK),
    WORKFLOW_NODE_TYPE_UNSUPPORTED(70007, "节点类型不支持", HttpStatus.OK),
    WORKFLOW_VERSION_CONFLICT(70008, "数据已被修改（乐观锁冲突）", HttpStatus.OK),
    WORKFLOW_SNAPSHOT_EXPIRED(70009, "重跑快照已过期", HttpStatus.OK),
    WORKFLOW_RUNNING(70010, "工作流正在运行", HttpStatus.OK),
    WORKFLOW_VARIABLE_INVALID(70011, "变量缺失或类型不匹配", HttpStatus.OK),
    WORKFLOW_TIMEOUT(70012, "工作流运行超时", HttpStatus.OK),
    WORKFLOW_DEFINITION_MISMATCH(70013, "工作流定义版本不一致", HttpStatus.OK),
    WORKFLOW_NOT_PUBLISHED(70014, "工作流尚未发布，无法在对话中执行", HttpStatus.OK),

    DAILY_QUOTA_EXHAUSTED(80001, "每日配额已用尽", HttpStatus.OK),
    CONCURRENT_LIMIT(80002, "并发回答数超出限制", HttpStatus.TOO_MANY_REQUESTS),
    RATE_LIMITED(80003, "请求过于频繁，请稍后再试", HttpStatus.TOO_MANY_REQUESTS),
    NOTIFICATION_NOT_FOUND(80009, "通知不存在或无权访问", HttpStatus.OK),
    ANNOUNCEMENT_NOT_FOUND(80010, "公告不存在或已删除", HttpStatus.OK),
    ALERT_CHANNEL_NOT_FOUND(80011, "告警通道不存在", HttpStatus.OK),
    DEBUG_RATE_LIMIT(80006, "调试接口调用过于频繁", HttpStatus.TOO_MANY_REQUESTS),
    AGENT_UNAVAILABLE(90001, "智能面不可用", HttpStatus.SERVICE_UNAVAILABLE),

    BAD_REQUEST(400, "请求参数不合法", HttpStatus.BAD_REQUEST),
    NOT_FOUND(404, "资源不存在", HttpStatus.NOT_FOUND),
    METHOD_NOT_ALLOWED(405, "请求方法不支持", HttpStatus.METHOD_NOT_ALLOWED),
    INTERNAL_ERROR(99999, "服务异常，请稍后重试", HttpStatus.INTERNAL_SERVER_ERROR);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;

    ErrorCode(int code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }
}
