package edu.campus.activity.service;

import org.springframework.stereotype.Service;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * V3 High-Concurrency Atomic Seat Pre-Deduction Gate.
 * Implements lock-free CAS pre-deduction & duplicate filtering in JVM memory
 * (architectural equivalent of Redis + Lua pre-deduction for single-server deployment),
 * allowing excess traffic to fast-fail in microseconds before touching DB locks.
 */
@Service
public class SeatCacheService {

    private final ConcurrentHashMap<Long, ActivitySeatGate> gates = new ConcurrentHashMap<>();

    public PreDeductOutcome tryPreDeduct(Long activityId, int maxCapacity, int currentRegistered, Long studentId) {
        ActivitySeatGate gate = gates.computeIfAbsent(activityId,
                id -> new ActivitySeatGate(Math.max(0, maxCapacity - currentRegistered)));

        if (!gate.claimedStudents.add(studentId)) {
            return PreDeductOutcome.DUPLICATE;
        }

        while (true) {
            int rem = gate.remaining.get();
            if (rem <= 0) {
                gate.claimedStudents.remove(studentId);
                return PreDeductOutcome.SOLD_OUT;
            }
            if (gate.remaining.compareAndSet(rem, rem - 1)) {
                return PreDeductOutcome.ACQUIRED;
            }
        }
    }

    public void rollbackPreDeduct(Long activityId, Long studentId) {
        ActivitySeatGate gate = gates.get(activityId);
        if (gate != null && gate.claimedStudents.remove(studentId)) {
            gate.remaining.incrementAndGet();
        }
    }

    public void releaseSeat(Long activityId, Long studentId) {
        ActivitySeatGate gate = gates.get(activityId);
        if (gate != null) {
            gate.claimedStudents.remove(studentId);
            gate.remaining.incrementAndGet();
        }
    }

    public void invalidate(Long activityId) {
        gates.remove(activityId);
    }

    public enum PreDeductOutcome {
        ACQUIRED,
        SOLD_OUT,
        DUPLICATE
    }

    private static final class ActivitySeatGate {
        final AtomicInteger remaining;
        final Set<Long> claimedStudents = ConcurrentHashMap.newKeySet();

        ActivitySeatGate(int initialRemaining) {
            this.remaining = new AtomicInteger(initialRemaining);
        }
    }
}
