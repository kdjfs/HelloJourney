package com.hellojourney.service;

import com.hellojourney.config.AppSettings;
import com.hellojourney.model.entity.Location;
import com.hellojourney.model.entity.WeatherInfo;
import com.hellojourney.model.vo.POIInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class MapDispatcher {
    private final AppSettings appSettings;
    private final GoogleMapService googleMapService;
    private final TencentMapService tencentMapService;
    private final AmapMapService amapMapService;
    private volatile boolean googleFailed = false;

    /** 天气结果缓存（城市 → 结果/时间戳），避免 Agent 多次重复查询耗尽配额。 */
    private final Map<String, CachedWeather> weatherCache = new ConcurrentHashMap<>();
    private static final long WEATHER_CACHE_TTL_MS = 30 * 60 * 1000L;

    public MapDispatcher(AppSettings appSettings, GoogleMapService googleMapService,
                         TencentMapService tencentMapService, AmapMapService amapMapService) {
        this.appSettings = appSettings;
        this.googleMapService = googleMapService;
        this.tencentMapService = tencentMapService;
        this.amapMapService = amapMapService;
    }

    public String getMapProvider() {
        if (hasText(appSettings.getGoogleMapsApiKey())) {
            return "google";
        }
        if (hasText(appSettings.getTencentMapsKey())) {
            return "tencent";
        }
        if (amapMapService.isConfigured()) {
            return "amap";
        }
        return "tencent";
    }

    public String getEffectiveMapProvider() {
        return providerOrder().get(0);
    }

    /**
     * 当前实际可用的地图服务链（按优先级排序）。
     *
     * <p>只把「配了 Key 的」服务放进链路：线上没配腾讯 Key 时，旧实现仍然每次都先打一遍腾讯、
     * 失败后再降级高德，既白花 0.4s+ 的限速等待，也在日志里刷一屏误导性的 WARN。</p>
     */
    private List<String> providerOrder() {
        boolean googleConfigured = hasText(appSettings.getGoogleMapsApiKey());
        boolean tencentConfigured = hasText(appSettings.getTencentMapsKey());
        boolean amapConfigured = amapMapService.isConfigured();

        List<String> order = new ArrayList<>(3);
        if (googleConfigured && !googleFailed) {
            order.add("google");
        }
        if (tencentConfigured) {
            order.add("tencent");
        }
        if (amapConfigured) {
            order.add("amap");
        }
        // 历史兜底：一个 Key 都没配时仍按腾讯链走（由腾讯服务自己报错），行为与旧版保持一致。
        if (!tencentConfigured && !amapConfigured) {
            order.add("tencent");
        }
        return order;
    }

    private void markGoogleFailed(String operation) {
        googleFailed = true;
        log.warn("[Dispatcher] Google {}失败（本次运行后续请求跳过 Google）", operation);
    }

    public synchronized void reset() {
        googleFailed = false;
        weatherCache.clear();
        tencentMapService.reset();
        googleMapService.reset();
        amapMapService.reset();
    }

    public Map<String, Double> geocodeUnified(String address, String city, String addressZh, String addressEn) {
        String fallbackAddress = hasText(addressZh) ? addressZh : address;
        for (String provider : providerOrder()) {
            Location loc;
            switch (provider) {
                case "google" -> {
                    String googleAddress = hasText(addressEn) ? addressEn : address;
                    loc = googleMapService.geocode(googleAddress, city);
                    if (loc == null) {
                        markGoogleFailed("地理编码");
                    }
                }
                case "tencent" -> loc = tencentMapService.geocode(fallbackAddress, city);
                default -> loc = amapMapService.geocode(fallbackAddress, city);
            }
            if (loc != null) {
                return Map.of("longitude", loc.getLongitude(), "latitude", loc.getLatitude());
            }
            log.debug("[Dispatcher] {} 地理编码无结果，尝试下一个地图服务: {}", provider, address);
        }
        // An empty result is safer than presenting Beijing's coordinates as a verified location.
        return Map.of();
    }

    public List<POIInfo> searchPoiUnified(String keywords, String city, boolean citylimit) {
        for (String provider : providerOrder()) {
            List<POIInfo> result;
            switch (provider) {
                case "google" -> {
                    result = List.of();
                    try {
                        result = googleMapService.searchPoi(keywords, city, citylimit);
                    } catch (Exception e) {
                        log.warn("[Dispatcher] Google POI搜索异常: {}", e.getMessage());
                    }
                    if (result == null || result.isEmpty()) {
                        markGoogleFailed("POI搜索");
                    }
                }
                case "tencent" -> result = tencentMapService.searchPoi(keywords, city, citylimit);
                default -> result = amapMapService.searchPoi(keywords, city, citylimit);
            }
            if (result != null && !result.isEmpty()) {
                return result;
            }
            log.debug("[Dispatcher] {} POI搜索无结果，尝试下一个地图服务: {} {}", provider, city, keywords);
        }
        return Collections.emptyList();
    }

    public List<WeatherInfo> getWeatherUnified(String city) {
        String cacheKey = city == null ? "" : city.trim();
        CachedWeather cached = weatherCache.get(cacheKey);
        if (cached != null && System.currentTimeMillis() - cached.createdAt < WEATHER_CACHE_TTL_MS) {
            return cached.result;
        }

        List<WeatherInfo> result = Collections.emptyList();
        for (String provider : providerOrder()) {
            List<WeatherInfo> candidate;
            switch (provider) {
                case "google" -> {
                    candidate = List.of();
                    try {
                        candidate = googleMapService.getWeather(city);
                    } catch (Exception e) {
                        log.warn("[Dispatcher] Google 天气查询异常: {}", e.getMessage());
                    }
                    if (candidate == null || candidate.isEmpty()) {
                        markGoogleFailed("天气查询");
                    }
                }
                case "tencent" -> candidate = tencentMapService.getWeather(city);
                default -> candidate = amapMapService.getWeather(city);
            }
            if (candidate != null && !candidate.isEmpty()) {
                result = candidate;
                break;
            }
            log.debug("[Dispatcher] {} 天气查询无结果，尝试下一个地图服务: {}", provider, city);
        }
        weatherCache.put(cacheKey, new CachedWeather(result));
        return result;
    }

    public Map<String, Object> planRouteUnified(String originAddress, String destinationAddress,
                                                  String originCity, String destinationCity, String routeType) {
        for (String provider : providerOrder()) {
            Map<String, Object> result;
            switch (provider) {
                case "google" -> {
                    result = Map.of();
                    try {
                        result = googleMapService.planRoute(originAddress, destinationAddress, originCity, destinationCity, routeType);
                    } catch (Exception e) {
                        log.warn("[Dispatcher] Google 路线规划异常: {}", e.getMessage());
                    }
                    if (result == null || result.isEmpty()) {
                        markGoogleFailed("路线规划");
                    }
                }
                case "tencent" -> result = tencentMapService.planRoute(originAddress, destinationAddress, originCity, destinationCity, routeType);
                default -> result = amapMapService.planRoute(originAddress, destinationAddress, originCity, destinationCity, routeType);
            }
            if (result != null && !result.isEmpty()) {
                return normalizeRouteResult(result, routeType);
            }
            log.debug("[Dispatcher] {} 路线规划无结果，尝试下一个地图服务: {} → {}", provider, originAddress, destinationAddress);
        }
        return Collections.emptyMap();
    }

    public Map<String, Object> getPoiDetailUnified(String poiId) {
        for (String provider : providerOrder()) {
            Map<String, Object> result;
            switch (provider) {
                case "google" -> {
                    result = Map.of();
                    try {
                        result = googleMapService.getPoiDetail(poiId);
                    } catch (Exception e) {
                        log.warn("[Dispatcher] Google POI详情异常: {}", e.getMessage());
                    }
                    if (result == null || result.isEmpty()) {
                        markGoogleFailed("POI详情");
                    }
                }
                case "tencent" -> result = tencentMapService.getPoiDetail(poiId);
                default -> result = amapMapService.getPoiDetail(poiId);
            }
            if (result != null && !result.isEmpty()) {
                return result;
            }
            log.debug("[Dispatcher] {} POI详情无结果，尝试下一个地图服务: {}", provider, poiId);
        }
        return Collections.emptyMap();
    }

    public List<String> getSubCities(String region) {
        if (!amapMapService.isConfigured()) {
            return Collections.emptyList();
        }
        List<String> result = amapMapService.getSubCities(region);
        log.info("[Dispatcher] 行政区划查询: region={} subCities={}", region,
                result.isEmpty() ? "[]" : result.size() + " 个");
        return result;
    }

    private Map<String, Object> normalizeRouteResult(Map<String, Object> result, String routeType) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        Object distance = result.get("distance");
        normalized.put("distance", distance instanceof Number ? ((Number) distance).doubleValue() : 0.0);
        Object duration = result.get("duration");
        normalized.put("duration", duration instanceof Number ? ((Number) duration).intValue() : 0);
        normalized.put("route_type", routeType);
        String description = (String) result.getOrDefault("description", "");
        if (description.isEmpty() && result.containsKey("distance_text")) {
            description = result.getOrDefault("distance_text", "") + ", " + result.getOrDefault("duration_text", "");
        }
        normalized.put("description", description);
        return normalized;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record CachedWeather(List<WeatherInfo> result, long createdAt) {
        CachedWeather(List<WeatherInfo> result) {
            this(result, System.currentTimeMillis());
        }
    }
}
