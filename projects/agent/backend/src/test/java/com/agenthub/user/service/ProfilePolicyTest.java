package com.agenthub.user.service;

import com.agenthub.common.error.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfilePolicyTest {

    @Test
    void nicknameIsTrimmedAndRequired() {
        assertEquals("小明", ProfilePolicy.requireNickname("  小明 "));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireNickname("   "));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireNickname("x".repeat(65)));
    }

    @Test
    void avatarOnlyAllowsHttpsOrSiteRelative() {
        assertEquals("https://example.com/a.png", ProfilePolicy.requireAvatar(" https://example.com/a.png "));
        assertEquals("/static/a.png", ProfilePolicy.requireAvatar("/static/a.png"));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireAvatar("http://example.com/a.png"));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireAvatar("//evil.example.com/a.png"));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireAvatar("javascript:alert(1)"));
    }

    @Test
    void preferencesRejectUnknownEnums() {
        assertEquals("dark", ProfilePolicy.requireTheme("dark"));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireTheme("blue"));
        assertEquals("deep", ProfilePolicy.requireMode("deep"));
        assertThrows(BusinessException.class, () -> ProfilePolicy.requireMode("workflow"));
    }

    @Test
    void kbIdsAreDeduplicatedAndLimited() {
        List<String> ids = ProfilePolicy.requireKbIds(List.of(" A ", "A", "B", " "));
        assertEquals(List.of("A", "B"), ids);
        assertThrows(BusinessException.class,
                () -> ProfilePolicy.requireKbIds(List.of("A", "B", "C", "D")));
        assertTrue(ProfilePolicy.requireKbIds(List.of()).isEmpty());
    }
}
