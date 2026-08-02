package com.prathamcodes.scattermerge.util;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public class HmacSecurityUtil {

    private static final String HMAC_SHA256 = "HmacSHA256";

    /**
     * Calculates the HMAC SHA-256 signature for a given payload using a secret key.
     * Returns the signature as a hexadecimal string.
     */
    public static String calculateHmac(String payload, String secret) {
        if (payload == null || secret == null) {
            throw new IllegalArgumentException("Payload and secret must not be null");
        }
        try {
            SecretKeySpec secretKeySpec = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256);
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(secretKeySpec);
            byte[] hmacBytes = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(hmacBytes);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("Failed to calculate HMAC SHA-256 signature", e);
        }
    }

    /**
     * Verifies if a given signature matches the signature computed for the payload.
     * Uses a constant-time comparison to prevent timing attacks.
     */
    public static boolean verifyHmac(String payload, String secret, String expectedSignature) {
        if (expectedSignature == null || payload == null || secret == null) {
            return false;
        }
        String calculatedSignature = calculateHmac(payload, secret);
        
        return MessageDigest.isEqual(
                calculatedSignature.getBytes(StandardCharsets.UTF_8), 
                expectedSignature.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder hexString = new StringBuilder();
        for (byte b : bytes) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) {
                hexString.append('0');
            }
            hexString.append(hex);
        }
        return hexString.toString();
    }
}
