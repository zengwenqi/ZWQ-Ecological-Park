package com.agenthub.auth.security;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private final JwtService jwtService = new JwtService(SECRET, "agenthub-test");

    @Test
    void shouldRoundTripAccessToken() {
        JwtService.IssuedToken issued = jwtService.issueAccessToken(
                "01J00000000000000000000001", "alice", "user", Duration.ofMinutes(15), "session-1", "web");

        JwtService.TokenPayload payload = jwtService.parseAccessToken(issued.token());

        assertEquals("01J00000000000000000000001", payload.userId());
        assertEquals("alice", payload.username());
        assertEquals("user", payload.role());
        assertEquals(issued.jti(), payload.jti());
        assertEquals("session-1", payload.sessionId());
        assertEquals("web", payload.deviceType());
        assertTrue(payload.expiresAt().isAfter(java.time.Instant.now()));
        assertNotNull(issued.token());
    }

    @Test
    void shouldRejectRefreshTokenOnAccessEndpoint() {
        JwtService.IssuedToken issued = jwtService.issueRefreshToken("u1", Duration.ofDays(1), "session-1", "web");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> jwtService.parseAccessToken(issued.token()));

        assertEquals(ErrorCode.TOKEN_TYPE_MISMATCH, ex.getErrorCode());
    }

    @Test
    void shouldRejectAccessTokenOnRefreshEndpoint() {
        JwtService.IssuedToken issued = jwtService.issueAccessToken("u1", "alice", "user", Duration.ofMinutes(15), "session-1", "web");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> jwtService.parseRefreshToken(issued.token()));

        assertEquals(ErrorCode.TOKEN_TYPE_MISMATCH, ex.getErrorCode());
    }

    @Test
    void shouldMapExpiredAccessTokenToUnauthorized() {
        JwtService.IssuedToken issued = jwtService.issueAccessToken("u1", "alice", "user", Duration.ofSeconds(-10), "session-1", "web");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> jwtService.parseAccessToken(issued.token()));

        assertEquals(ErrorCode.UNAUTHORIZED, ex.getErrorCode());
    }

    @Test
    void shouldMapExpiredRefreshTokenToRefreshInvalid() {
        JwtService.IssuedToken issued = jwtService.issueRefreshToken("u1", Duration.ofSeconds(-10), "session-1", "web");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> jwtService.parseRefreshToken(issued.token()));

        assertEquals(ErrorCode.REFRESH_TOKEN_INVALID, ex.getErrorCode());
    }

    @Test
    void shouldRejectTokenSignedByAnotherSecret() {
        JwtService other = new JwtService("ffffffffffffffffffffffffffffffffffffffffffffffff", "agenthub-test");
        JwtService.IssuedToken issued = other.issueAccessToken("u1", "alice", "user", Duration.ofMinutes(15), "session-1", "web");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> jwtService.parseAccessToken(issued.token()));

        assertEquals(ErrorCode.UNAUTHORIZED, ex.getErrorCode());
    }

    @Test
    void shouldRejectShortSecret() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short", "agenthub-test"));
    }
}
