package com.hellojourney.service;

import com.hellojourney.model.entity.Attraction;
import com.hellojourney.model.entity.DayPlan;
import com.hellojourney.model.entity.Location;
import com.hellojourney.model.entity.TripPlan;
import com.hellojourney.model.vo.AttractionImageResult;
import com.hellojourney.model.vo.POIInfo;
import com.hellojourney.service.image.AttractionImageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 行程生成后的「景点落地」环节：把 LLM 写出来的景点名匹配到真实地图 POI，
 * 回填 poi_id / 坐标 / 地址 / 封面图，并打上可核驗（verified）标记。
 *
 * <p>背景：LLM 输出的景点默认 {@code poi_id} 为空、{@code image_url} 为空、{@code verification_status=ai_suggested}，
 * 结果页只能靠 {@code /api/poi/photo} 逐张图猜，Review 也永远报 poi_needs_verification。
 * 这里在 Review 之前做一次确定性的地图核驗（高德 POI 文本搜索 + 图片解析），
 * 让「已核驗」的景点在响应里自带 poi_id 与 image_url。</p>
 *
 * <p>成本控制：每个「城市+景点名」的 POI 匹配缓存 1 小时；整轮核驗有 25s 总预算，
 * 超时/异常都只降级为「不标记 verified」，绝不影响行程生成成功。</p>
 */
@Slf4j
@Service
public class PlanAttractionEnricher {
    private static final long ENRICH_DEADLINE_MS = 25_000L;
    private static final int MAX_ATTRACTIONS = 15;
    private static final long POI_CACHE_TTL_MS = 60 * 60 * 1000L;
    private static final int POI_CACHE_MAX_ENTRIES = 500;
    private static final Pattern NOISE = Pattern.compile("[\\s\\p{Punct}·、，。；：（）()\\[\\]【】《》]");
    private static final List<String> NON_ATTRACTION_MARKERS = List.of(
            "人民政府", "街道办", "派出所", "居委会", "村委会",
            "管理局", "有限公司", "分公司", "分局", "委员会", "办事处");

    private final MapDispatcher mapDispatcher;
    private final AttractionImageService attractionImageService;
    private final Map<String, CachedPoi> poiCache = new ConcurrentHashMap<>();

    public PlanAttractionEnricher(MapDispatcher mapDispatcher, AttractionImageService attractionImageService) {
        this.mapDispatcher = mapDispatcher;
        this.attractionImageService = attractionImageService;
    }

    /** 原地补全行程里的景点数据；任何异常都只记日志，不向上抛。 */
    public void enrich(TripPlan plan) {
        if (plan == null || plan.getDays() == null || plan.getDays().isEmpty()) {
            return;
        }
        long deadline = System.currentTimeMillis() + ENRICH_DEADLINE_MS;
        int processed = 0;
        for (DayPlan day : plan.getDays()) {
            if (day == null || day.getAttractions() == null || day.getAttractions().isEmpty()) {
                continue;
            }
            String city = resolveCity(day, plan);
            if (city.isBlank()) {
                continue;
            }
            for (Attraction attraction : day.getAttractions()) {
                if (attraction == null || attraction.getName() == null || attraction.getName().isBlank()) {
                    continue;
                }
                if (processed >= MAX_ATTRACTIONS || System.currentTimeMillis() > deadline) {
                    log.info("plan_enrichment_budget_exhausted processed={}", processed);
                    return;
                }
                processed++;
                try {
                    enrichOne(attraction, city);
                } catch (RuntimeException exception) {
                    log.warn("plan_enrichment_failed attraction={}", attraction.getName(), exception);
                }
            }
        }
        log.info("plan_enrichment_done attractions={}", processed);
    }

    private void enrichOne(Attraction attraction, String city) {
        POIInfo poi = matchPoi(attraction.getName(), city);

        boolean hasPoi = poi != null && poi.getId() != null && !poi.getId().isBlank();
        if (hasPoi) {
            attraction.setPoiId(poi.getId());
            if (isUsableLocation(poi.getLocation())) {
                attraction.setLocation(poi.getLocation());
            }
            if (isBlank(attraction.getAddress()) && !isBlank(poi.getAddress())) {
                attraction.setAddress(poi.getAddress());
            }
        }

        if (isBlank(attraction.getImageUrl())) {
            AttractionImageResult image = attractionImageService.resolveImage(
                    attraction.getName(), city, attraction.getPoiId());
            if (image != null && image.isVerified() && !image.getImageUrl().isBlank()) {
                attraction.setImageUrl(image.getImageUrl());
                if (isBlank(attraction.getPoiId()) && !isBlank(image.getMatchedPoiId())) {
                    attraction.setPoiId(image.getMatchedPoiId());
                }
            }
        }

        // verified 是有代价的承诺：Review 会校验 source/provider/verified_at/poi_id 与坐标，
        // 缺一项就别标，保持 ai_suggested 让前端继续提示「待核实」。
        if (isBlank(attraction.getPoiId()) || !isUsableLocation(attraction.getLocation())) {
            return;
        }
        attraction.setSource("map_api");
        attraction.setProvider(mapDispatcher.getEffectiveMapProvider());
        if (isBlank(attraction.getVerifiedAt())) {
            attraction.setVerifiedAt(Instant.now().toString());
        }
        attraction.setVerificationStatus("verified");
    }

    private POIInfo matchPoi(String name, String city) {
        String key = city + "|" + name;
        CachedPoi cached = poiCache.get(key);
        if (cached != null && System.currentTimeMillis() - cached.createdAt() < POI_CACHE_TTL_MS) {
            return cached.poi();
        }
        POIInfo matched = null;
        try {
            List<POIInfo> candidates = mapDispatcher.searchPoiUnified(name, city, true);
            matched = selectBestMatch(candidates == null ? Collections.emptyList() : candidates, name);
        } catch (RuntimeException exception) {
            log.warn("plan_enrichment_poi_search_failed name={} type={}", name, exception.getClass().getSimpleName());
        }
        if (poiCache.size() > POI_CACHE_MAX_ENTRIES) {
            poiCache.clear();
        }
        poiCache.put(key, new CachedPoi(matched, System.currentTimeMillis()));
        return matched;
    }

    /** 名称匹配：完全一致 > 官方名包含请求名（允许「西湖」→「杭州西湖风景名胜区」）> 请求名包含官方名。 */
    private POIInfo selectBestMatch(List<POIInfo> candidates, String requestedName) {
        String requested = normalize(requestedName);
        if (requested.isEmpty()) {
            return null;
        }
        POIInfo best = null;
        int bestScore = 0;
        int bestLength = Integer.MAX_VALUE;
        for (POIInfo candidate : candidates) {
            if (candidate == null || isBlank(candidate.getName()) || isBlank(candidate.getId())) {
                continue;
            }
            String official = normalize(candidate.getName());
            if (official.isEmpty() || isNonAttractionName(official)) {
                continue;
            }
            int score;
            if (official.equals(requested)) {
                score = 3;
            } else if (official.contains(requested) || requested.contains(official)) {
                score = 2;
            } else {
                continue;
            }
            // 同分时取更短的名字：西湖 → 优先「西湖景区」而不是「杭州西湖风景名胜区（某分园）」
            if (score > bestScore || (score == bestScore && official.length() < bestLength)) {
                bestScore = score;
                bestLength = official.length();
                best = candidate;
            }
        }
        return bestScore >= 2 ? best : null;
    }

    /** 行政区/公司类同名 POI 不是景点，别把「西湖区人民政府」当成「西湖」。 */
    private boolean isNonAttractionName(String official) {
        for (String marker : NON_ATTRACTION_MARKERS) {
            if (official.contains(marker)) {
                return true;
            }
        }
        // 行政区名（西湖区/上城区）长度都很短；「杭州西湖风景名胜区」这类景区名明显更长，不能一刀切。
        return official.endsWith("区") && official.length() <= 4
                && !official.contains("园") && !official.contains("景");
    }

    private String resolveCity(DayPlan day, TripPlan plan) {
        if (!isBlank(day.getCity())) {
            return day.getCity().trim();
        }
        if (!isBlank(plan.getCity())) {
            return plan.getCity().trim();
        }
        if (plan.getCities() != null && !plan.getCities().isEmpty() && !isBlank(plan.getCities().get(0))) {
            return plan.getCities().get(0).trim();
        }
        return "";
    }

    private boolean isUsableLocation(Location location) {
        return location != null && !(location.getLatitude() == 0 && location.getLongitude() == 0);
    }

    private String normalize(String value) {
        if (value == null) {
            return "";
        }
        return NOISE.matcher(value.trim().toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record CachedPoi(POIInfo poi, long createdAt) {
    }
}
