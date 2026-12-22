package edu.campus.activity;

import edu.campus.activity.service.GeofenceService;
import edu.campus.activity.service.RateLimiterService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CampusActivityVerificationTests {

    @Test
    void geofenceHaversineDistanceAndBoundary() {
        GeofenceService geofence = new GeofenceService();
        double centerLat = 31.230400;
        double centerLng = 121.473700;

        // Same point -> 0m (inside)
        assertEquals(0.0, geofence.calculateDistanceMeters(centerLat, centerLng, centerLat, centerLng));
        assertTrue(geofence.isWithinFence(centerLat, centerLng, centerLat, centerLng, 100.0));

        // ~67m north -> inside 100m fence
        double nearDist = geofence.calculateDistanceMeters(centerLat + 0.00060, centerLng, centerLat, centerLng);
        assertTrue(nearDist > 50.0 && nearDist < 80.0);
        assertTrue(geofence.isWithinFence(centerLat + 0.00060, centerLng, centerLat, centerLng, 100.0));

        // ~111m north -> outside 100m fence
        double farDist = geofence.calculateDistanceMeters(centerLat + 0.00100, centerLng, centerLat, centerLng);
        assertTrue(farDist > 105.0);
        assertFalse(geofence.isWithinFence(centerLat + 0.00100, centerLng, centerLat, centerLng, 100.0));
    }

    @Test
    void checkinRateLimiterBlocksBruteForce() {
        RateLimiterService limiter = new RateLimiterService(5);
        String key = "checkin:1:100";
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allowCheckinAttempt(key));
        }
        assertFalse(limiter.allowCheckinAttempt(key));
    }
}
