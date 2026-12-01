package com.agenthub.auth.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IpMatcherTest {

    @Test
    void shouldValidateSupportedRules() {
        assertTrue(IpMatcher.isValidRule("127.0.0.1"));
        assertTrue(IpMatcher.isValidRule("10.0.0.0/8"));
        assertTrue(IpMatcher.isValidRule("0.0.0.0/0"));
        assertTrue(IpMatcher.isValidRule("::1"));
        assertFalse(IpMatcher.isValidRule(""));
        assertFalse(IpMatcher.isValidRule("256.0.0.1"));
        assertFalse(IpMatcher.isValidRule("10.0.0.0/33"));
        assertFalse(IpMatcher.isValidRule("10.0.0.0/8/8"));
        assertFalse(IpMatcher.isValidRule("abc"));
    }

    @Test
    void shouldAllowWhenRulesEmpty() {
        assertTrue(IpMatcher.matches("1.2.3.4", List.of()));
        assertTrue(IpMatcher.matches("1.2.3.4", null));
    }

    @Test
    void shouldMatchSingleAddressAndCidr() {
        assertTrue(IpMatcher.matches("10.1.2.3", List.of("10.1.2.3")));
        assertFalse(IpMatcher.matches("10.1.2.4", List.of("10.1.2.3")));
        assertTrue(IpMatcher.matches("10.1.2.3", List.of("10.0.0.0/8")));
        assertTrue(IpMatcher.matches("10.1.2.3", List.of("192.168.0.0/16", "10.0.0.0/8")));
        assertFalse(IpMatcher.matches("11.1.2.3", List.of("10.0.0.0/8")));
        assertTrue(IpMatcher.matches("1.2.3.4", List.of("0.0.0.0/0")));
    }

    @Test
    void shouldTreatLoopbackEqually() {
        assertTrue(IpMatcher.matches("::1", List.of("127.0.0.1")));
        assertTrue(IpMatcher.matches("127.0.0.1", List.of("::1")));
        assertFalse(IpMatcher.matches("::1", List.of("10.0.0.0/8")));
    }

    @Test
    void shouldMatchIpv6Exactly() {
        assertTrue(IpMatcher.matches("fe80::1", List.of("fe80::1")));
        assertFalse(IpMatcher.matches("fe80::2", List.of("fe80::1")));
    }

    @Test
    void shouldRejectUnknownAddressWhenRulesExist() {
        assertFalse(IpMatcher.matches(null, List.of("10.0.0.0/8")));
        assertFalse(IpMatcher.matches("", List.of("10.0.0.0/8")));
    }
}
