package com.agenthub.common.util;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CursorCodecTest {

    @Test
    void roundTripKeepsKeyTimeAndId() {
        LocalDateTime time = LocalDateTime.ofInstant(Instant.ofEpochMilli(1761696000123L), ZoneOffset.UTC);
        String cursor = CursorCodec.encode("c1", time, "01J8Z9K3M4N5P6Q7R8S9T0");

        CursorCodec.Cursor decoded = CursorCodec.decode(cursor);

        assertNotNull(decoded);
        assertEquals("c1", decoded.key());
        assertEquals(1761696000123L, decoded.timestampMillis());
        assertEquals("01J8Z9K3M4N5P6Q7R8S9T0", decoded.id());
        assertEquals(time, decoded.toUtcLocalDateTime());
        assertTrue(decoded.flag());
    }

    @Test
    void flagReflectsLastKeyChar() {
        String cursor = CursorCodec.encodeMillis("m0", 1L, "A");
        assertFalse(CursorCodec.decode(cursor).flag());
    }

    @Test
    void invalidCursorIsIgnored() {
        assertNull(CursorCodec.decode(null));
        assertNull(CursorCodec.decode(""));
        assertNull(CursorCodec.decode("not-base64!!"));
        assertNull(CursorCodec.decode(java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("v2:c0:1:A".getBytes())));
        assertNull(CursorCodec.decode(java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("v1:c0:abc:A".getBytes())));
    }
}
