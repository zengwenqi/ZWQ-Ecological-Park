package com.agenthub.auth.service;

import com.agenthub.user.entity.User;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * T-17：忘记密码邮件通道在未配置/不可达时降级为日志。
 */
class PasswordResetMailerTest {

    private User user() {
        User user = new User();
        user.setId("u1");
        user.setUsername("alice");
        user.setNickname("爱丽丝");
        user.setEmail("alice@agenthub.local");
        return user;
    }

    @Test
    void disabledMailerShouldReturnFalseWithoutThrowing() {
        PasswordResetMailer mailer = new PasswordResetMailer(
                false, "no-reply@agenthub.local", "http://localhost:5173",
                "localhost", 25, "", "", false, false);

        assertFalse(mailer.send(user(), "token-abc"));
    }

    @Test
    void resetUrlShouldJoinBaseAndToken() {
        PasswordResetMailer mailer = new PasswordResetMailer(
                false, "no-reply@agenthub.local", "http://localhost:5173/",
                "localhost", 25, "", "", false, false);

        assertEquals("http://localhost:5173/reset-password?token=token-abc",
                mailer.buildResetUrl("token-abc"));
    }

    @Test
    void unreachableSmtpShouldDegradeInsteadOfFailing() {
        PasswordResetMailer mailer = new PasswordResetMailer(
                true, "no-reply@agenthub.local", "http://localhost:5173",
                "127.0.0.1", 1, "", "", false, false);

        assertFalse(mailer.send(user(), "token-abc"));
    }
}
