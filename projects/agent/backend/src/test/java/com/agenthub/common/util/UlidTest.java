package com.agenthub.common.util;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UlidTest {

    @Test
    void shouldGenerateCrockfordBase32OfFixedLength() {
        String ulid = Ulid.generate();
        assertEquals(26, ulid.length());
        assertTrue(ulid.matches("[0-9A-HJKMNP-TV-Z]{26}"), "非法字符: " + ulid);
    }

    @Test
    void shouldBeMonotonicForCallsInSameMillisecond() {
        String previous = Ulid.generate();
        for (int i = 0; i < 5000; i++) {
            String current = Ulid.generate();
            assertTrue(previous.compareTo(current) < 0, "ULID 未保持单调递增");
            previous = current;
        }
    }

    @Test
    void shouldNotCollide() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 10000; i++) {
            ids.add(Ulid.generate());
        }
        assertEquals(10000, ids.size());
    }
}
