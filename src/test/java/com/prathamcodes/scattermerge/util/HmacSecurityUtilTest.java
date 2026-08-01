package com.prathamcodes.scattermerge.util;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HmacSecurityUtilTest {

    @Test
    void testCalculateHmacAndVerify() {
        String payload = "{\"test\": \"payload\"}";
        String secret = "super-secret-key-123456";

        String signature = HmacSecurityUtil.calculateHmac(payload, secret);
        assertNotNull(signature);
        assertFalse(signature.isEmpty());

        // Verify correct signature succeeds
        assertTrue(HmacSecurityUtil.verifyHmac(payload, secret, signature));

        // Verify wrong signature fails
        assertFalse(HmacSecurityUtil.verifyHmac(payload, secret, "wrong-signature"));

        // Verify wrong payload fails
        assertFalse(HmacSecurityUtil.verifyHmac("wrong-payload", secret, signature));

        // Verify wrong secret fails
        assertFalse(HmacSecurityUtil.verifyHmac(payload, "wrong-secret", signature));
    }
}
