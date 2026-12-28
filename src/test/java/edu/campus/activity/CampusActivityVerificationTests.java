package edu.campus.activity;

import edu.campus.activity.service.GeofenceService;
import edu.campus.activity.service.RateLimiterService;
import edu.campus.activity.service.SeatCacheService;
import edu.campus.activity.service.TotpCheckinService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CampusActivityVerificationTests {

    @Test
    void circleGeofenceHaversineDistanceAndBoundary() {
        GeofenceService geofence = new GeofenceService();
        double centerLat = 31.230400;
        double centerLng = 121.473700;

        assertEquals(0.0, geofence.calculateDistanceMeters(centerLat, centerLng, centerLat, centerLng));
        assertTrue(geofence.isWithinFence(centerLat, centerLng, centerLat, centerLng, 100.0));

        double nearDist = geofence.calculateDistanceMeters(centerLat + 0.00060, centerLng, centerLat, centerLng);
        assertTrue(nearDist > 50.0 && nearDist < 80.0);
        assertTrue(geofence.isWithinFence(centerLat + 0.00060, centerLng, centerLat, centerLng, 100.0));

        double farDist = geofence.calculateDistanceMeters(centerLat + 0.00100, centerLng, centerLat, centerLng);
        assertTrue(farDist > 105.0);
        assertFalse(geofence.isWithinFence(centerLat + 0.00100, centerLng, centerLat, centerLng, 100.0));
    }

    @Test
    void polygonGeofenceRayCastingVerification() {
        GeofenceService geofence = new GeofenceService();
        List<GeofenceService.GeoPoint> stadium = List.of(
                new GeofenceService.GeoPoint(31.2323, 121.4754),
                new GeofenceService.GeoPoint(31.2323, 121.4776),
                new GeofenceService.GeoPoint(31.2337, 121.4776),
                new GeofenceService.GeoPoint(31.2337, 121.4754)
        );
        // Inside stadium
        assertTrue(geofence.isPointInPolygon(31.2330, 121.4765, stadium));
        // On edge
        assertTrue(geofence.isPointInPolygon(31.2323, 121.4765, stadium));
        // Outside stadium
        assertFalse(geofence.isPointInPolygon(31.2345, 121.4765, stadium));
        assertFalse(geofence.isPointInPolygon(31.2330, 121.4740, stadium));
    }

    @Test
    void dynamicTotpCodeGenerationAndExpiry() {
        TotpCheckinService totp = new TotpCheckinService(30);
        String secret = totp.generateSecret();
        String current = totp.currentCode(secret);
        assertEquals(6, current.length());
        assertTrue(totp.verify(secret, current, true));

        String stale = totp.codeForStep(secret, totp.currentStep() - 5);
        assertFalse(totp.verify(secret, stale, true));
    }

    @Test
    void seatCachePreDeductionBlocksOversellAndDuplicates() {
        SeatCacheService cache = new SeatCacheService();
        Long actId = 999L;
        assertEquals(SeatCacheService.PreDeductOutcome.ACQUIRED, cache.tryPreDeduct(actId, 2, 0, 1L));
        assertEquals(SeatCacheService.PreDeductOutcome.DUPLICATE, cache.tryPreDeduct(actId, 2, 0, 1L));
        assertEquals(SeatCacheService.PreDeductOutcome.ACQUIRED, cache.tryPreDeduct(actId, 2, 0, 2L));
        assertEquals(SeatCacheService.PreDeductOutcome.SOLD_OUT, cache.tryPreDeduct(actId, 2, 0, 3L));

        cache.releaseSeat(actId, 1L);
        assertEquals(SeatCacheService.PreDeductOutcome.ACQUIRED, cache.tryPreDeduct(actId, 2, 1, 3L));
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
