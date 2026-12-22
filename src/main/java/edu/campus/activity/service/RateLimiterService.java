package edu.campus.activity.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class RateLimiterService {

    private static final long WINDOW_MS = 60_000L;
    private final int maxCheckinAttemptsPerMinute;
    private final ConcurrentHashMap<String, Deque<Long>> attempts = new ConcurrentHashMap<>();

    public RateLimiterService(@Value("${app.security.checkin-max-attempts-per-minute:5}") int maxAttempts) {
        this.maxCheckinAttemptsPerMinute = maxAttempts;
    }

    public boolean allowCheckinAttempt(String key) {
        long now = System.currentTimeMillis();
        Deque<Long> timestamps = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && now - timestamps.peekFirst() > WINDOW_MS) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxCheckinAttemptsPerMinute) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    public void clear(String key) {
        attempts.remove(key);
    }

    public int getMaxCheckinAttemptsPerMinute() {
        return maxCheckinAttemptsPerMinute;
    }
}
