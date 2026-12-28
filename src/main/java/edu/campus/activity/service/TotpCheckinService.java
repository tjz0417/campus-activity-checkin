package edu.campus.activity.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

/**
 * Rolling HMAC-SHA256 TOTP Check-in Code generator (anti-screenshot proxy check-in defense).
 */
@Service
public class TotpCheckinService {

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final SecureRandom random = new SecureRandom();
    private final long stepSeconds;

    public TotpCheckinService(@Value("${app.security.totp-step-seconds:30}") long stepSeconds) {
        this.stepSeconds = Math.max(10L, stepSeconds);
    }

    public String generateSecret() {
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public long currentStep() {
        return Instant.now().getEpochSecond() / stepSeconds;
    }

    public long remainingSeconds() {
        long now = Instant.now().getEpochSecond();
        return stepSeconds - (now % stepSeconds);
    }

    public long getStepSeconds() {
        return stepSeconds;
    }

    public String currentCode(String secret) {
        return codeForStep(secret, currentStep());
    }

    public String codeForStep(String secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            StringBuilder sb = new StringBuilder(6);
            for (int i = 0; i < 6; i++) {
                int idx = (hash[i] & 0xFF) % ALPHABET.length();
                sb.append(ALPHABET.charAt(idx));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute TOTP code", e);
        }
    }

    public boolean verify(String secret, String candidateCode, boolean allowPreviousWindow) {
        if (secret == null || secret.isBlank() || candidateCode == null || candidateCode.isBlank()) {
            return false;
        }
        String normalized = candidateCode.trim().toUpperCase(Locale.ROOT);
        long step = currentStep();
        if (codeForStep(secret, step).equals(normalized)) {
            return true;
        }
        return allowPreviousWindow && codeForStep(secret, step - 1).equals(normalized);
    }
}
