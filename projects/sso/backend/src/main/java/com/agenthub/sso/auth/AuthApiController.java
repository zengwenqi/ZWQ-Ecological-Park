package com.agenthub.sso.auth;

import com.agenthub.sso.common.ApiException;
import com.agenthub.sso.common.RsaCipher;
import com.agenthub.sso.oidc.LoginGuard;
import com.agenthub.sso.oidc.OidcProperties;
import com.agenthub.sso.oidc.SsoSessionService;
import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 身份中心前端的账号接口：登录、注册、登出、会话查询。
 *
 * <p>与 OIDC 端点分开：这里只服务本站 SPA，返回 JSON；
 * 站点登录仍然只走标准授权码流程，业务方拿不到这里的能力。</p>
 */
@RestController
@RequestMapping("/api/auth")
public class AuthApiController {

    private static final Logger log = LoggerFactory.getLogger(AuthApiController.class);

    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9_-]{2,23}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final SsoUserService users;
    private final SsoSessionService sessions;
    private final LoginGuard guard;
    private final PasswordPolicy passwordPolicy;
    private final RegisterProperties registerProperties;
    private final VerifyCodeStore codes;
    private final MailService mail;
    private final OidcProperties oidcProperties;
    private final RsaCipher rsaCipher;

    public AuthApiController(SsoUserService users,
                             SsoSessionService sessions,
                             LoginGuard guard,
                             PasswordPolicy passwordPolicy,
                             RegisterProperties registerProperties,
                             VerifyCodeStore codes,
                             MailService mail,
                             OidcProperties oidcProperties,
                             RsaCipher rsaCipher) {
        this.users = users;
        this.sessions = sessions;
        this.guard = guard;
        this.passwordPolicy = passwordPolicy;
        this.registerProperties = registerProperties;
        this.codes = codes;
        this.mail = mail;
        this.oidcProperties = oidcProperties;
        this.rsaCipher = rsaCipher;
    }

    public record LoginRequest(String account, String password, Boolean remember) {
    }

    public record RegisterCodeRequest(String email) {
    }

    public record RegisterRequest(String username, String email, String password, String code, String nickname) {
    }

    public record ResetCodeRequest(String email) {
    }

    public record ResetPasswordRequest(String email, String code, String password) {
    }

    @GetMapping("/config")
    public Map<String, Object> config() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("registerEnabled", registerProperties.enabled());
        body.put("passwordMinLength", registerProperties.passwordMinLength());
        body.put("mailConfigured", mail.available());
        body.put("devCodeExposed", registerProperties.exposeCode() && !mail.available());
        body.put("issuer", oidcProperties.issuer());
        return body;
    }

    /**
     * 前端敏感字段加密用的 RSA 公钥（PEM）。公开接口，只下发公钥，私钥不出服务端。
     */
    @GetMapping("/public-key")
    public Map<String, Object> publicKey() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("algorithm", "RSA-2048/PKCS1Padding");
        body.put("prefix", RsaCipher.PREFIX);
        body.put("publicKey", rsaCipher.getPublicKeyPem());
        return body;
    }

    @GetMapping("/session")
    public Map<String, Object> session(HttpServletRequest request) {
        SsoSessionService.Current current = sessions.current(request);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("loggedIn", current.loggedIn());
        if (current.loggedIn()) {
            body.put("user", UserView.of(current.user()));
            body.put("loginAt", current.sso().authTime());
        }
        return body;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody LoginRequest payload,
                                     HttpServletRequest request,
                                     HttpServletResponse response) {
        String account = payload.account() == null ? "" : payload.account().trim();
        if (!StringUtils.hasText(account) || !StringUtils.hasText(payload.password())) {
            throw ApiException.badRequest("请输入账号和密码");
        }
        if (guard.locked(account)) {
            throw ApiException.tooManyRequests("尝试次数过多，请 5 分钟后再试");
        }
        // 密码只以 AH1 密文出现在请求体里，明文永远不离开浏览器
        String password = rsaCipher.decryptOrThrow(payload.password());
        SsoUser user = users.authenticate(account, password);
        if (user == null) {
            guard.recordFailure(account);
            log.info("身份中心登录失败 account={}", account);
            throw ApiException.badRequest("账号或密码不正确");
        }
        guard.reset(account);

        boolean remember = Boolean.TRUE.equals(payload.remember());
        String sid = sessions.start(user, remember, deviceType(request));
        response.addHeader(HttpHeaders.SET_COOKIE,
                sessions.cookie(sid, request, oidcProperties.ssoTtl()).toString());
        log.info("身份中心登录成功 username={}", user.getUsername());
        return Map.of("loggedIn", true, "user", UserView.of(user));
    }

    @PostMapping("/register/code")
    public Map<String, Object> registerCode(@RequestBody RegisterCodeRequest payload) {
        if (!registerProperties.enabled()) {
            throw ApiException.forbidden("当前未开放自助注册");
        }
        String email = payload.email() == null ? "" : payload.email().trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) {
            throw ApiException.badRequest("请输入有效的邮箱地址");
        }
        if (users.emailTaken(email)) {
            throw ApiException.conflict("该邮箱已注册，可以直接登录");
        }
        VerifyCodeStore.Issued issued = codes.issue(email);
        boolean delivered = mail.sendCode(email, issued.code());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("delivered", delivered);
        if (!delivered && registerProperties.exposeCode()) {
            // 本地没配 SMTP：把码直接回给前端，避免为了自测去搭邮件服务
            body.put("devCode", issued.code());
        }
        return body;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody RegisterRequest payload,
                                        HttpServletRequest request,
                                        HttpServletResponse response) {
        if (!registerProperties.enabled()) {
            throw ApiException.forbidden("当前未开放自助注册");
        }
        String username = payload.username() == null ? "" : payload.username().trim().toLowerCase(Locale.ROOT);
        String email = payload.email() == null ? "" : payload.email().trim().toLowerCase(Locale.ROOT);
        if (!USERNAME.matcher(username).matches()) {
            throw ApiException.badRequest("账号需为 3-24 位小写字母、数字、下划线或短横线");
        }
        if (!EMAIL.matcher(email).matches()) {
            throw ApiException.badRequest("请输入有效的邮箱地址");
        }
        if (users.usernameTaken(username)) {
            throw ApiException.conflict("这个账号已被使用，换一个试试");
        }
        if (users.emailTaken(email)) {
            throw ApiException.conflict("该邮箱已注册，可以直接登录");
        }
        // 先解密再校验强度：策略只能看明文，密文长度没有意义
        String password = rsaCipher.decryptOrThrow(payload.password());
        passwordPolicy.check(password, username);
        codes.verify(email, payload.code());

        SsoUser user = users.create(username, email, password,
                StringUtils.hasText(payload.nickname()) ? payload.nickname() : username, null, "user");
        String sid = sessions.start(user, false, deviceType(request));
        response.addHeader(HttpHeaders.SET_COOKIE,
                sessions.cookie(sid, request, oidcProperties.ssoTtl()).toString());
        log.info("身份中心注册成功 username={}", username);
        return Map.of("loggedIn", true, "user", UserView.of(user));
    }

    /**
     * 找回密码第一步：发送重置验证码。
     *
     * <p>无论邮箱是否注册都返回 ok，但只对存在的账号真正发信，避免接口成为账号枚举器；
     * 冷却与错误次数限制由 {@link VerifyCodeStore} 统一处理。</p>
     */
    @PostMapping("/reset/code")
    public Map<String, Object> resetCode(@RequestBody ResetCodeRequest payload) {
        String email = payload.email() == null ? "" : payload.email().trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) {
            throw ApiException.badRequest("请输入有效的邮箱地址");
        }
        SsoUser user = users.findByEmail(email);
        boolean registered = user != null && user.active();
        VerifyCodeStore.Issued issued = codes.issueReset(email);
        boolean delivered = registered && mail.sendResetCode(email, issued.code());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("delivered", delivered);
        if (registered && !delivered && registerProperties.exposeCode()) {
            body.put("devCode", issued.code());
        }
        return body;
    }

    /**
     * 找回密码第二步：校验验证码后重置密码，并撤销该账号的全部会话。
     */
    @PostMapping("/reset")
    public Map<String, Object> resetPassword(@RequestBody ResetPasswordRequest payload) {
        String email = payload.email() == null ? "" : payload.email().trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(email).matches()) {
            throw ApiException.badRequest("请输入有效的邮箱地址");
        }
        SsoUser user = users.findByEmail(email);
        if (user == null || !user.active()) {
            throw ApiException.badRequest("验证码不正确或已过期");
        }
        // 先解密再校验强度：策略只能看明文；用账号名做「不能与账号相同」检查
        String password = rsaCipher.decryptOrThrow(payload.password());
        passwordPolicy.check(password, user.getUsername());
        codes.verifyReset(email, payload.code());

        users.updatePassword(user.getId(), password);
        int revoked = sessions.revokeAll(user.getId());
        log.info("身份中心重置密码成功 username={} revokedSessions={}", user.getUsername(), revoked);
        return Map.of("ok", true);
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response) {
        String sid = sessions.cookieValue(request);
        sessions.end(sid);
        response.addHeader(HttpHeaders.SET_COOKIE,
                sessions.cookie("", request, Duration.ZERO).toString());
        return Map.of("ok", true);
    }

    private String deviceType(HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        if (!StringUtils.hasText(ua)) {
            return "web";
        }
        String lower = ua.toLowerCase(Locale.ROOT);
        if (lower.contains("mobile") || lower.contains("android") || lower.contains("iphone")) {
            return "mobile";
        }
        return "web";
    }
}
