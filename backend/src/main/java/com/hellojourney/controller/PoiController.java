package com.hellojourney.controller;

import com.hellojourney.service.MapDispatcher;
import com.hellojourney.service.XhsService;
import com.hellojourney.service.image.AttractionImageService;
import com.hellojourney.service.image.XhsImageProxyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/poi")
@RequiredArgsConstructor
public class PoiController {
    private final MapDispatcher mapDispatcher;
    private final AttractionImageService attractionImageService;
    private final XhsImageProxyService xhsImageProxyService;
    private final XhsService xhsService;

    @GetMapping("/detail/{poiId}")
    @Operation(summary = "获取POI详情", description = "根据POI ID获取详细信息")
    public ResponseEntity<Map<String, Object>> getPoiDetail(@Parameter(name = "poiId", description = "POI唯一标识", required = true) @PathVariable String poiId) {
        try {
            Map<String, Object> result = mapDispatcher.getPoiDetailUnified(poiId);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", "获取POI详情成功");
            response.put("data", result);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("获取POI详情失败: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "获取POI详情失败: " + e.getMessage());
        }
    }

    @GetMapping("/search")
    @Operation(summary = "搜索POI", description = "根据关键词和城市搜索兴趣点")
    public ResponseEntity<Map<String, Object>> searchPoi(
            @Parameter(name = "keywords", description = "搜索关键词", required = true) @RequestParam String keywords,
            @Parameter(name = "city", description = "城市名称", example = "北京") @RequestParam(defaultValue = "北京") String city) {
        try {
            var result = mapDispatcher.searchPoiUnified(keywords, city, true);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", "搜索成功");
            response.put("data", result);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("搜索POI失败: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "搜索POI失败: " + e.getMessage());
        }
    }

    @GetMapping("/xhs-image")
    @Operation(summary = "小红书图片代理", description = "按景点名解析首图，或按小红书 CDN 直链代理（笔记封面/大图）；服务端带 Referer 下载，避免直链 403 与过期")
    public ResponseEntity<byte[]> getXhsAttractionImage(
            @Parameter(name = "name", description = "景点名称") @RequestParam(required = false) String name,
            @Parameter(name = "city", description = "城市名称") @RequestParam(required = false, defaultValue = "") String city,
            @Parameter(name = "url", description = "小红书 CDN 图片直链（优先于 name）") @RequestParam(required = false) String url) {
        if (url != null && !url.isBlank()) {
            return xhsImageProxyService.loadImageByUrl(url)
                    .map(payload -> ResponseEntity.ok()
                            .contentType(MediaType.parseMediaType(payload.contentType()))
                            .cacheControl(CacheControl.maxAge(Duration.ofHours(6)).cachePublic())
                            .body(payload.bytes()))
                    .orElseGet(() -> ResponseEntity.notFound().build());
        }
        if (name == null || name.isBlank() || name.length() > 80 || city.length() > 80) {
            return ResponseEntity.badRequest().build();
        }

        return xhsImageProxyService.loadImage(name, city)
                .map(payload -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(payload.contentType()))
                        .cacheControl(CacheControl.maxAge(Duration.ofHours(6)).cachePublic())
                        .body(payload.bytes()))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/photo")
    @Operation(summary = "获取景点图片", description = "按城市和景点POI身份解析已验证的真实景点图片")
    public ResponseEntity<Map<String, Object>> getAttractionPhoto(
            @Parameter(name = "name", description = "景点名称", required = true) @RequestParam String name,
            @Parameter(name = "city", description = "城市名称", required = true) @RequestParam String city,
            @Parameter(name = "poiId", description = "已有POI ID") @RequestParam(required = false) String poiId) {
        if (name.isBlank() || name.length() > 80 || city.isBlank() || city.length() > 80
                || poiId != null && poiId.length() > 128) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "景点名称、城市或 POI ID 参数无效"
            ));
        }
        try {
            var data = attractionImageService.resolveImage(name, city, poiId);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", data.isVerified() ? "获取图片成功" : "暂无已验证图片");
            response.put("data", data);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("获取景点图片失败 (type={})", e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "获取景点图片失败");
        }
    }

    @GetMapping("/xhs-notes")
    @Operation(summary = "景点小红书攻略", description = "按城市+景点名搜索小红书笔记；默认优先用 7 天本地快照，refresh=true 才重新请求小红书")
    public ResponseEntity<Map<String, Object>> getXhsNotes(
            @Parameter(name = "name", description = "景点名称", required = true) @RequestParam String name,
            @Parameter(name = "city", description = "城市名称") @RequestParam(required = false, defaultValue = "") String city,
            @Parameter(name = "refresh", description = "true=跳过缓存重新抓取") @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        if (name.isBlank() || name.length() > 80 || city.length() > 80) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "景点名称或城市参数无效"));
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", Map.of("attraction", name, "city", city, "notes", List.of()));
        try {
            List<Map<String, Object>> notes = xhsService.searchAttractionNotes(name, city, refresh);
            response.put("success", true);
            response.put("message", notes.isEmpty() ? "empty" : "ok");
            response.put("data", Map.of("attraction", name, "city", city, "notes", notes));
            return ResponseEntity.ok(response);
        } catch (XhsService.XhsCookieExpiredError exception) {
            log.warn("[景点攻略] 小红书 Cookie 失效: {}", exception.getMessage());
            response.put("success", false);
            response.put("code", "XHS_COOKIE_EXPIRED");
            response.put("message", "小红书 Cookie 已失效，请到「设置 → 小红书 Cookie 管理」更新后重试");
            return ResponseEntity.ok(response);
        } catch (XhsService.XhsFetchError exception) {
            log.warn("[景点攻略] 小红书搜索受限: {}", exception.getMessage());
            response.put("success", false);
            response.put("code", "XHS_SEARCH_LIMITED");
            response.put("message", "小红书搜索被临时限制（风控），等几分钟再点「重新获取」；如果一直这样，请到设置更新小红书 Cookie");
            return ResponseEntity.ok(response);
        } catch (Exception exception) {
            log.warn("[景点攻略] 小红书笔记抓取失败: {}", exception.getMessage());
            response.put("success", false);
            response.put("message", "暂时没能抓到小红书攻略，稍后再试");
            return ResponseEntity.ok(response);
        }
    }

    @GetMapping("/xhs-note")
    @Operation(summary = "小红书笔记详情", description = "点开某条笔记时拉取正文与图片")
    public ResponseEntity<Map<String, Object>> getXhsNote(
            @Parameter(name = "id", description = "笔记 ID", required = true) @RequestParam String id,
            @Parameter(name = "token", description = "xsec_token") @RequestParam(required = false, defaultValue = "") String token) {
        if (id.isBlank() || id.length() > 64) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "笔记 ID 无效"));
        }
        try {
            Map<String, Object> detail = xhsService.getAttractionNoteDetail(id, token);
            if (detail.isEmpty()) {
                return ResponseEntity.ok(Map.of("success", false, "message", "没有拿到这篇笔记的内容"));
            }
            return ResponseEntity.ok(Map.of("success", true, "message", "ok", "data", detail));
        } catch (XhsService.XhsCookieExpiredError exception) {
            return ResponseEntity.ok(Map.of("success", false, "code", "XHS_COOKIE_EXPIRED",
                    "message", "小红书 Cookie 已失效，请到设置更新后重试"));
        } catch (Exception exception) {
            log.warn("[景点攻略] 笔记详情失败: {}", exception.getMessage());
            return ResponseEntity.ok(Map.of("success", false, "message", "笔记详情加载失败"));
        }
    }

    @GetMapping("/xhs-comments")
    @Operation(summary = "小红书笔记热门评论", description = "取笔记点赞最高的 5 条评论，供攻略详情展示")
    public ResponseEntity<Map<String, Object>> getXhsComments(
            @Parameter(name = "id", description = "笔记 ID", required = true) @RequestParam String id,
            @Parameter(name = "token", description = "xsec_token") @RequestParam(required = false, defaultValue = "") String token) {
        if (id.isBlank() || id.length() > 64) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", "笔记 ID 无效"));
        }
        try {
            List<Map<String, Object>> comments = xhsService.getNoteComments(id, token);
            return ResponseEntity.ok(Map.of("success", true, "message", "ok",
                    "data", Map.of("comments", comments)));
        } catch (Exception exception) {
            log.warn("[景点攻略] 评论加载失败: {}", exception.getMessage());
            return ResponseEntity.ok(Map.of("success", false, "message", "评论加载失败",
                    "data", Map.of("comments", List.of())));
        }
    }
}
