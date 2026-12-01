package com.agenthub.auth.service;

import com.agenthub.user.entity.User;
import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Properties;

/**
 * 邮件通道（05 §12.1 A-10）：当前承载忘记密码重置链接与登录设备验证码两类投递。
 *
 * <p>通过 {@code agenthub.mail.enabled} 与 SMTP 参数控制；未启用时重置链接只写入服务端日志，
 * 登录验证码则由调用方降级为监控模式（不发送、不拦截）。
 * 重置链接发信失败降级为日志输出，不向调用方抛出异常，避免通过响应差异枚举邮箱；
 * 登录验证码则由调用方按 {@link Delivery} 结果决策（发送失败应终止登录让用户重试）。</p>
 */
@Component
public class PasswordResetMailer {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetMailer.class);

    static final String RESET_PATH = "/reset-password?token=";
    private static final int TIMEOUT_MILLIS = 5000;

    private final boolean enabled;
    private final String from;
    private final String resetUrlBase;
    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final boolean starttls;
    private final boolean ssl;

    public PasswordResetMailer(@Value("${agenthub.mail.enabled:false}") boolean enabled,
                               @Value("${agenthub.mail.from:no-reply@agenthub.local}") String from,
                               @Value("${agenthub.mail.reset-url-base:http://localhost:5173}") String resetUrlBase,
                               @Value("${agenthub.mail.smtp.host:localhost}") String host,
                               @Value("${agenthub.mail.smtp.port:25}") int port,
                               @Value("${agenthub.mail.smtp.username:}") String username,
                               @Value("${agenthub.mail.smtp.password:}") String password,
                               @Value("${agenthub.mail.smtp.starttls:false}") boolean starttls,
                               @Value("${agenthub.mail.smtp.ssl:false}") boolean ssl) {
        this.enabled = enabled;
        this.from = from;
        this.resetUrlBase = resetUrlBase;
        this.host = host;
        this.port = port;
        this.username = username;
        this.password = password;
        this.starttls = starttls;
        this.ssl = ssl;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 登录验证码投递结果：区分通道未启用与发送失败，调用方据此决定拦截或降级 */
    public enum Delivery { DISABLED, SENT, FAILED }

    /**
     * 投递重置链接。
     *
     * @return true 表示已通过 SMTP 发出；false 表示降级为日志输出
     */
    public boolean send(User user, String rawToken) {
        String url = buildResetUrl(rawToken);
        if (!enabled) {
            log.info("邮件通道未启用，密码重置链接已输出到日志 email={} url={}", user.getEmail(), url);
            return false;
        }
        try {
            deliver(user.getEmail(), "枢栈跃迁 · 密码重置", buildResetText(user, url));
            log.info("密码重置邮件已发送 email={}", user.getEmail());
            return true;
        } catch (MessagingException | RuntimeException ex) {
            log.warn("密码重置邮件发送失败，降级为日志输出 email={} reason={} url={}",
                    user.getEmail(), ex.getMessage(), url);
            return false;
        }
    }

    /**
     * 投递新设备登录验证码。
     *
     * <p>通道未启用时调用方应走监控模式（不挑战直接放行），
     * 这里返回 {@link Delivery#DISABLED} 仅为兜底；发送失败返回 {@link Delivery#FAILED}，
     * 调用方必须终止登录并提示重试，不得静默降级。</p>
     */
    public Delivery sendLoginCode(User user, String code) {
        if (!enabled) {
            log.info("邮件通道未启用，登录验证码未发送 email={}", user.getEmail());
            return Delivery.DISABLED;
        }
        try {
            deliver(user.getEmail(), "枢栈跃迁 · 新设备登录验证", buildLoginCodeText(user, code));
            log.info("登录验证码邮件已发送 email={}", user.getEmail());
            return Delivery.SENT;
        } catch (MessagingException | RuntimeException ex) {
            log.warn("登录验证码邮件发送失败 email={} reason={}", user.getEmail(), ex.getMessage());
            return Delivery.FAILED;
        }
    }

    String buildResetUrl(String rawToken) {
        String base = resetUrlBase.endsWith("/")
                ? resetUrlBase.substring(0, resetUrlBase.length() - 1)
                : resetUrlBase;
        return base + RESET_PATH + rawToken;
    }

    private void deliver(String to, String subject, String text) throws MessagingException {
        Properties props = new Properties();
        props.put("mail.smtp.host", host);
        props.put("mail.smtp.port", String.valueOf(port));
        props.put("mail.smtp.auth", String.valueOf(!username.isBlank()));
        props.put("mail.smtp.starttls.enable", String.valueOf(starttls));
        props.put("mail.smtp.ssl.enable", String.valueOf(ssl));
        props.put("mail.smtp.connectiontimeout", String.valueOf(TIMEOUT_MILLIS));
        props.put("mail.smtp.timeout", String.valueOf(TIMEOUT_MILLIS));
        props.put("mail.smtp.writetimeout", String.valueOf(TIMEOUT_MILLIS));

        Authenticator authenticator = username.isBlank() ? null : new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password);
            }
        };
        Session session = Session.getInstance(props, authenticator);
        MimeMessage message = new MimeMessage(session);
        try {
            message.setFrom(new InternetAddress(from, "枢栈跃迁", StandardCharsets.UTF_8.name()));
            message.setSubject(subject, StandardCharsets.UTF_8.name());
            message.setText(text, StandardCharsets.UTF_8.name(), "plain");
        } catch (UnsupportedEncodingException ex) {
            throw new MessagingException("邮件编码不可用", ex);
        }
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to));
        message.setSentDate(new Date());
        Transport.send(message);
    }

    private String buildResetText(User user, String url) {
        String nickname = user.getNickname() == null || user.getNickname().isBlank()
                ? user.getUsername()
                : user.getNickname();
        return nickname + "，您好：\n\n"
                + "我们收到重置枢栈跃迁账户密码的请求，请点击下方链接完成重置（30 分钟内有效，仅可使用一次）：\n"
                + url + "\n\n"
                + "如果并非本人操作，请忽略本邮件，您的密码不会被修改。\n"
                + "—— 枢栈跃迁 安全中心\n";
    }

    private String buildLoginCodeText(User user, String code) {
        String nickname = user.getNickname() == null || user.getNickname().isBlank()
                ? user.getUsername()
                : user.getNickname();
        return nickname + "，您好：\n\n"
                + "检测到您的账号正在一台新设备上登录枢栈跃迁，请输入以下验证码完成验证：\n\n"
                + "    " + code + "\n\n"
                + "验证码 5 分钟内有效，仅可验证一次。\n"
                + "如果并非本人操作，请立即修改账户密码，并可在「设置 - 账号安全 - 登录设备」中撤销该设备。\n"
                + "—— 枢栈跃迁 安全中心\n";
    }
}
