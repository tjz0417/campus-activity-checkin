package edu.campus.activity.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.Activity;
import edu.campus.activity.model.GeofenceType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class GeofenceService {

    private static final double EARTH_RADIUS_METERS = 6371000.0;
    private static final double EDGE_EPSILON = 1e-9;

    private final ObjectMapper objectMapper;

    public GeofenceService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public GeofenceService() {
        this(new ObjectMapper());
    }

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

    /**
     * Ray-Casting Point-in-Polygon algorithm (supports arbitrary non-convex campus buildings/fields).
     */
    public boolean isPointInPolygon(double lat, double lng, List<GeoPoint> polygon) {
        validateCoordinate(lat, lng);
        if (polygon == null || polygon.size() < 3) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POLYGON", "多边形电子围栏至少需要 3 个顶点");
        }
        boolean inside = false;
        int n = polygon.size();
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double yi = polygon.get(i).lat();
            double xi = polygon.get(i).lng();
            double yj = polygon.get(j).lat();
            double xj = polygon.get(j).lng();

            if (isPointOnSegment(lat, lng, yi, xi, yj, xj)) {
                return true;
            }
            boolean intersect = ((yi > lat) != (yj > lat))
                    && (lng < (xj - xi) * (lat - yi) / ((yj - yi) == 0 ? EDGE_EPSILON : (yj - yi)) + xi);
            if (intersect) {
                inside = !inside;
            }
        }
        return inside;
    }

    public List<GeoPoint> parseAndValidatePolygon(String polygonJson) {
        if (polygonJson == null || polygonJson.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POLYGON", "多边形围栏顶点数据不能为空");
        }
        try {
            List<GeoPoint> pts = objectMapper.readValue(polygonJson, new TypeReference<>() {});
            if (pts == null || pts.size() < 3 || pts.size() > 30) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POLYGON", "多边形电子围栏顶点数须在 3~30 个之间");
            }
            for (GeoPoint p : pts) {
                validateCoordinate(p.lat(), p.lng());
            }
            return pts;
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_POLYGON", "多边形围栏 JSON 格式错误");
        }
    }

    public GeoPoint calculateCentroid(List<GeoPoint> polygon) {
        double avgLat = polygon.stream().mapToDouble(GeoPoint::lat).average().orElse(0.0);
        double avgLng = polygon.stream().mapToDouble(GeoPoint::lng).average().orElse(0.0);
        return new GeoPoint(Math.round(avgLat * 1_000_000.0) / 1_000_000.0,
                Math.round(avgLng * 1_000_000.0) / 1_000_000.0);
    }

    public GeofenceEvaluation evaluateActivityFence(Activity activity, double userLat, double userLng) {
        double distToCenter = calculateDistanceMeters(userLat, userLng, activity.getFenceLat(), activity.getFenceLng());
        if (activity.getFenceType() == GeofenceType.POLYGON && activity.getFencePolygonJson() != null && !activity.getFencePolygonJson().isBlank()) {
            List<GeoPoint> polygon = parseAndValidatePolygon(activity.getFencePolygonJson());
            boolean inside = isPointInPolygon(userLat, userLng, polygon);
            return new GeofenceEvaluation(inside, distToCenter, GeofenceType.POLYGON);
        }
        boolean inside = distToCenter <= activity.getFenceRadiusMeters();
        return new GeofenceEvaluation(inside, distToCenter, GeofenceType.CIRCLE);
    }

    private boolean isPointOnSegment(double py, double px, double y1, double x1, double y2, double x2) {
        double cross = Math.abs((py - y1) * (x2 - x1) - (px - x1) * (y2 - y1));
        if (cross > 1e-10) {
            return false;
        }
        return px >= Math.min(x1, x2) - EDGE_EPSILON && px <= Math.max(x1, x2) + EDGE_EPSILON
                && py >= Math.min(y1, y2) - EDGE_EPSILON && py <= Math.max(y1, y2) + EDGE_EPSILON;
    }

    public void validateCoordinate(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isNaN(lng) || lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COORDINATE", "经纬度坐标不合法");
        }
    }

    public record GeoPoint(double lat, double lng) {}
    public record GeofenceEvaluation(boolean inside, double distanceMeters, GeofenceType fenceType) {}
}
