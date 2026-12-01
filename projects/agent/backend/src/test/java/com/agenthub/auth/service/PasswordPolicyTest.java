package com.agenthub.auth.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PasswordPolicyTest {

    @Test
    void shouldAcceptLettersAndDigits() {
        assertDoesNotThrow(() -> PasswordPolicy.validate("Admin@12345"));
        assertDoesNotThrow(() -> PasswordPolicy.validate("abcd1234"));
        assertDoesNotThrow(() -> PasswordPolicy.validate("a12345678901234567890123456789012345678901234567890123456789012"));
    }

    @Test
    void shouldRejectNullOrTooShort() {
        assertWeakPassword(null);
        assertWeakPassword("a1b2c3d");
    }

    @Test
    void shouldRejectTooLong() {
        assertWeakPassword("a1".repeat(33));
    }

    @Test
    void shouldRejectPasswordWithoutDigit() {
        assertWeakPassword("abcdefgh");
    }

    @Test
    void shouldRejectPasswordWithoutLetter() {
        assertWeakPassword("12345678");
    }

    private void assertWeakPassword(String password) {
        BusinessException ex = assertThrows(BusinessException.class, () -> PasswordPolicy.validate(password));
        assertEquals(ErrorCode.WEAK_PASSWORD, ex.getErrorCode());
    }
}
