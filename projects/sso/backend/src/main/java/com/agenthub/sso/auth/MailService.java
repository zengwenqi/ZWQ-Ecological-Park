package com.agenthub.sso.auth;

import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

/**
 * 验证码邮件。没配 SMTP 时静默降级：只记日志，由注册接口把验证码回显给本地开发用。
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final ObjectProvider<JavaMailSender> senderProvider;
    private final String from;

    public MailService(ObjectProvider<JavaMailSender> senderProvider,
                       @Value("${sso.mail.from:no-reply@agenthub.local}") String from) {
        this.senderProvider = senderProvider;
        this.from = from;
    }

    public boolean available() {
        return senderProvider.getIfAvailable() != null;
    }

    /** 返回是否真的投递成功；失败不抛异常，避免注册被邮件服务拖垮 */
    public boolean sendCode(String to, String code) {
        JavaMailSender sender = senderProvider.getIfAvailable();
        if (sender == null) {
            log.info("[身份中心] 未配置 SMTP，验证码 {} -> {}", code, to);
            return false;
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject("AgentHub 统一身份 · 注册验证码");
            helper.setText("""
                    <div style="font-family:-apple-system,'PingFang SC',sans-serif;padding:24px;color:#1c1d22">
                      <p style="font-size:15px;margin:0 0 12px">你的注册验证码是</p>
                      <p style="font-size:30px;letter-spacing:8px;font-weight:600;margin:0 0 16px">%s</p>
                      <p style="font-size:13px;color:#6b6f7a;margin:0">10 分钟内有效。若不是你本人操作，请忽略这封邮件。</p>
                    </div>
                    """.formatted(code), true);
            sender.send(message);
            return true;
        } catch (Exception ex) {
            log.warn("验证码邮件发送失败 to={} reason={}", to, ex.getMessage());
            return false;
        }
    }

    /** 找回密码验证码邮件；失败只记日志并由调用方决定是否回显 */
    public boolean sendResetCode(String to, String code) {
        JavaMailSender sender = senderProvider.getIfAvailable();
        if (sender == null) {
            log.info("[身份中心] 未配置 SMTP，重置验证码 {} -> {}", code, to);
            return false;
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject("AgentHub 统一身份 · 找回密码验证码");
            helper.setText("""
                    <div style="font-family:-apple-system,'PingFang SC',sans-serif;padding:24px;color:#1c1d22">
                      <p style="font-size:15px;margin:0 0 12px">你正在重置 AgentHub 账号密码，验证码是</p>
                      <p style="font-size:30px;letter-spacing:8px;font-weight:600;margin:0 0 16px">%s</p>
                      <p style="font-size:13px;color:#6b6f7a;margin:0">10 分钟内有效，仅限本人使用。若不是你本人操作，请忽略这封邮件，你的密码不会有任何变化。</p>
                    </div>
                    """.formatted(code), true);
            sender.send(message);
            return true;
        } catch (Exception ex) {
            log.warn("重置验证码邮件发送失败 to={} reason={}", to, ex.getMessage());
            return false;
        }
    }

    public String safeFrom() {
        return StringUtils.hasText(from) ? from : "no-reply@agenthub.local";
    }
}
