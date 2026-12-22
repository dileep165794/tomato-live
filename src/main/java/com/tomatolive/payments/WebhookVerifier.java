package com.tomatolive.payments;

import com.tomatolive.common.ApiException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Verifies X-Signature: t=&lt;unix seconds&gt;,v1=&lt;hex HMAC-SHA256(secret, "t." + raw body)&gt;. */
public final class WebhookVerifier {
    private static final long TOLERANCE_SECONDS = 300;

    private WebhookVerifier() {}

    public static void verify(String header, byte[] body, String secret, long nowEpochSeconds) {
        String t = null;
        String v1 = null;
        if (header != null) {
            for (String part : header.split(",")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length != 2) {
                    continue;
                }
                if (kv[0].equals("t")) {
                    t = kv[1];
                } else if (kv[0].equals("v1")) {
                    v1 = kv[1];
                }
            }
        }
        if (t == null || v1 == null || !t.matches("\\d{1,12}") || !v1.matches("[0-9a-fA-F]{64}")) {
            throw invalid("Missing or malformed X-Signature header");
        }
        if (Math.abs(nowEpochSeconds - Long.parseLong(t)) > TOLERANCE_SECONDS) {
            throw invalid("Signature timestamp is outside the 300 second window");
        }
        if (!MessageDigest.isEqual(hmac(secret, t, body), HexFormat.of().parseHex(v1))) {
            throw invalid("Signature mismatch");
        }
    }

    static byte[] hmac(String secret, String t, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((t + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is unavailable", e);
        }
    }

    private static ApiException invalid(String message) {
        return ApiException.unauthorized("INVALID_SIGNATURE", message);
    }
}
