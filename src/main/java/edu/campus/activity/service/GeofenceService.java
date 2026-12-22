package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class GeofenceService {

    private static final double EARTH_RADIUS_METERS = 6371000.0;

    /**
     * Computes great-circle distance in meters using the Haversine formula.
     */
    public double calculateDistanceMeters(double lat1, double lng1, double lat2, double lng2) {
        validateCoordinate(lat1, lng1);
        validateCoordinate(lat2, lng2);

        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double radLat1 = Math.toRadians(lat1);
        double radLat2 = Math.toRadians(lat2);

        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(radLat1) * Math.cos(radLat2)
                * Math.sin(dLng / 2.0) * Math.sin(dLng / 2.0);
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a));
        return Math.round(EARTH_RADIUS_METERS * c * 100.0) / 100.0;
    }

    public boolean isWithinFence(double userLat, double userLng,
                                 double fenceLat, double fenceLng,
                                 double radiusMeters) {
        return calculateDistanceMeters(userLat, userLng, fenceLat, fenceLng) <= radiusMeters;
    }

    public void validateCoordinate(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isNaN(lng) || lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COORDINATE", "经纬度坐标不合法");
        }
    }
}
