package com.hellojourney.controller;

import com.hellojourney.agent.TripPlannerAgent;
import com.hellojourney.config.AppSettings;
import com.hellojourney.config.RuntimeSettingsManager;
import com.hellojourney.model.dto.LlmProviderConfig;
import com.hellojourney.model.dto.RuntimeSettingsPayload;
import com.hellojourney.service.MapDispatcher;
import com.hellojourney.service.LlmModelCatalogService;
import com.hellojourney.service.LlmService;
import com.hellojourney.service.XhsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;

@Slf4j
@RestController
@RequestMapping("/api/settings")
@RequiredArgsConstructor
@Tag(name = "系统设置", description = "运行时配置管理、LLM供应商管理")
public class SettingsController {
    private final RuntimeSettingsManager runtimeSettingsManager;
    private final LlmService llmService;
    private final MapDispatcher mapDispatcher;
    private final TripPlannerAgent tripPlannerAgent;
    private final AppSettings appSettings;
    private final XhsService xhsService;
    private final LlmModelCatalogService modelCatalogService;

    @GetMapping("")
    @Operation(summary = "获取当前配置", description = "获取所有运行时配置项，包括地图Key、LLM供应商列表等")
    public ResponseEntity<Map<String, Object>> getSettings() {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("message", "ok");
        response.put("data", publicSettings(runtimeSettingsManager.getRuntimeSettings()));
        return ResponseEntity.ok(response);
    }

    @PutMapping("")
    @Operation(summary = "保存配置", description = "更新运行时配置，保存后立即生效并持久化")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "配置保存成功"),
            @ApiResponse(responseCode = "500", description = "保存配置失败")
    })
    public ResponseEntity<Map<String, Object>> saveSettings(
            @RequestHeader(value = "X-HelloJourney-Admin-Token", required = false) String adminToken,
            @RequestBody RuntimeSettingsPayload payload) {
        ResponseEntity<Map<String, Object>> rejection = authorizeSecretUpdate(adminToken);
        if (rejection != null) {
            return rejection;
        }
        try {
            Map<String, Object> updates = new LinkedHashMap<>();
            if (payload.getTencentMapsKey() != null) updates.put("tencent_maps_key", payload.getTencentMapsKey());
            if (payload.getGoogleMapsApiKey() != null) updates.put("google_maps_api_key", payload.getGoogleMapsApiKey());
            if (payload.getAmapMapsKey() != null) updates.put("amap_maps_key", payload.getAmapMapsKey());
            if (payload.getXhsCookie() != null) updates.put("xhs_cookie", payload.getXhsCookie());
            if (payload.getLlmActiveProvider() != null) updates.put("llm_active_provider", payload.getLlmActiveProvider());
            if (payload.getLlmProviders() != null) updates.put("llm_providers", payload.getLlmProviders());

            Map<String, Object> updated = runtimeSettingsManager.updateRuntimeSettings(updates);

            llmService.reset();
            mapDispatcher.reset();
            tripPlannerAgent.reset();
            if (payload.getXhsCookie() != null) {
                // 换了新 Cookie 就把风控冷却清掉，允许立即重试一次搜索
                xhsService.resetGuideSearchCooldown();
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", "配置已保存并立即生效");
            response.put("data", publicSettings(updated));
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.warn("运行时配置保存失败 (type={})", e.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "保存配置失败");
        }
    }

    /**
     * 校验一段小红书 Cookie 是否可用（不写入配置）。
     * 与 PUT /api/settings 同样需要管理员令牌，且需开启 allow-secret-updates。
     */
    @PostMapping("/xhs-cookie/validate")
    @Operation(summary = "校验小红书 Cookie", description = "用传入的 Cookie 试抓一次小红书页面，返回是否有效及原因")
    public ResponseEntity<Map<String, Object>> validateXhsCookie(
            @RequestHeader(value = "X-HelloJourney-Admin-Token", required = false) String adminToken,
            @RequestBody(required = false) Map<String, String> payload) {
        ResponseEntity<Map<String, Object>> rejection = authorizeSecretUpdate(adminToken);
        if (rejection != null) {
            return rejection;
        }

        String cookie = payload == null ? null : payload.get("cookie");
        Map<String, Object> validation = xhsService.validateCookie(cookie);
        if (Boolean.TRUE.equals(validation.get("valid"))) {
            xhsService.resetGuideSearchCooldown();
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", Boolean.TRUE.equals(validation.get("valid")));
        response.put("message", validation.get("message"));
        response.put("data", validation);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/llm-providers")
    @Operation(summary = "获取LLM供应商列表", description = "获取所有LLM供应商配置及可用状态")
    public ResponseEntity<Map<String, Object>> getLlmProviders() {
        Map<String, Object> settings = publicSettings(runtimeSettingsManager.getRuntimeSettings());
        List<Map<String, Object>> providers = (List<Map<String, Object>>) settings.getOrDefault("llm_providers", List.of());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("message", "ok");
        response.put("data", Map.of(
                "active_provider", appSettings.getLlmActiveProvider(),
                "providers", providers
        ));
        return ResponseEntity.ok(response);
    }

    /**
     * 拉取 OpenAI 兼容中转站的可用模型。
     *
     * <p>密钥只由服务端持有：浏览器把地址与密钥发给本接口，服务端带 Bearer 去请求
     * {@code {baseUrl}/models}，只回模型 id。密钥不会被回显，也不写进日志。</p>
     */
    @PostMapping("/llm/models")
    @Operation(summary = "拉取中转站可用模型", description = "服务端携带密钥请求 OpenAI 兼容的 /models 接口，返回模型 id 列表")
    public ResponseEntity<Map<String, Object>> listLlmModels(
            @RequestHeader(value = "X-HelloJourney-Admin-Token", required = false) String adminToken,
            @RequestBody(required = false) Map<String, String> payload) {
        ResponseEntity<Map<String, Object>> rejection = authorizeSecretUpdate(adminToken);
        if (rejection != null) {
            return rejection;
        }

        String baseUrl = payload == null ? null : trimToNull(payload.get("base_url"));
        String apiKey = payload == null ? null : trimToNull(payload.get("api_key"));

        // 未重新填写时复用当前激活供应商的配置，便于打开面板后直接刷新列表
        if (baseUrl == null || apiKey == null) {
            AppSettings.LlmConfig llm = appSettings.getLlm();
            LlmProviderConfig active = llm != null ? llm.getActiveProviderConfig() : null;
            if (active != null) {
                if (baseUrl == null) baseUrl = trimToNull(active.getBaseUrl());
                if (apiKey == null) apiKey = trimToNull(active.getApiKey());
            }
        }
        if (baseUrl == null || apiKey == null) {
            return messageResponse(HttpStatus.BAD_REQUEST, false, "请填写中转站地址与密钥");
        }

        try {
            List<String> models = modelCatalogService.listModels(baseUrl, apiKey);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("base_url", baseUrl);
            data.put("models", models);
            data.put("count", models.size());
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("success", true);
            response.put("message", models.isEmpty() ? "中转站未返回可用模型" : "ok");
            response.put("data", data);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            return messageResponse(HttpStatus.BAD_REQUEST, false, e.getMessage());
        } catch (IOException e) {
            log.warn("拉取模型列表失败 (baseUrl={})", baseUrl);
            return messageResponse(HttpStatus.BAD_GATEWAY, false, e.getMessage());
        }
    }

    /**
     * 当前中转站可用的模型列表（只读、公开）。
     *
     * <p>AI 助手面板要能随时切模型，但让用户为了看一个下拉框去填管理员令牌不合理，
     * 所以这里公开"模型 id 列表"：不含密钥，密钥仍只存在服务端。结果缓存 5 分钟。</p>
     */
    @GetMapping("/llm/models")
    @Operation(summary = "当前可用模型列表", description = "返回当前激活中转站可用的模型 id（不含任何密钥）")
    public ResponseEntity<Map<String, Object>> availableModels() {
        Map<String, Object> response = new LinkedHashMap<>();
        AppSettings.LlmConfig llm = appSettings.getLlm();
        LlmProviderConfig active = llm != null ? llm.getActiveProviderConfig() : null;
        String baseUrl = active == null ? null : trimToNull(active.getBaseUrl());
        String apiKey = active == null ? null : trimToNull(active.getApiKey());

        if (baseUrl == null || apiKey == null) {
            response.put("success", true);
            response.put("message", "当前供应商没有可枚举的模型（未配置地址或密钥）");
            response.put("data", Map.of("models", List.of(), "count", 0));
            return ResponseEntity.ok(response);
        }

        try {
            List<String> models = modelCatalogService.listModelsCached(baseUrl, apiKey);
            response.put("success", true);
            response.put("message", "ok");
            response.put("data", Map.of("base_url", baseUrl, "models", models, "count", models.size()));
            return ResponseEntity.ok(response);
        } catch (IOException | IllegalArgumentException e) {
            log.warn("枚举可用模型失败 (baseUrl={})", baseUrl);
            response.put("success", true);
            response.put("message", e.getMessage());
            response.put("data", Map.of("models", List.of(), "count", 0));
            return ResponseEntity.ok(response);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static ResponseEntity<Map<String, Object>> messageResponse(
            HttpStatus status, boolean success, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", success);
        response.put("message", message);
        return ResponseEntity.status(status).body(response);
    }

    private ResponseEntity<Map<String, Object>> authorizeSecretUpdate(String suppliedToken) {
        AppSettings.SettingsSecurityConfig security = appSettings.getSettings();
        if (security == null || !security.isAllowSecretUpdates()) {
            return forbidden("运行时敏感配置修改未启用");
        }

        String expectedToken = security.getAdminToken();
        if (expectedToken == null || expectedToken.isBlank()
                || suppliedToken == null || suppliedToken.isBlank()
                || !MessageDigest.isEqual(
                        expectedToken.getBytes(StandardCharsets.UTF_8),
                        suppliedToken.getBytes(StandardCharsets.UTF_8))) {
            return forbidden("无权修改运行时敏感配置");
        }
        return null;
    }

    private ResponseEntity<Map<String, Object>> forbidden(String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", false);
        response.put("message", message);
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> publicSettings(Map<String, Object> raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (raw == null) return result;

        Set<String> publicKeys = Set.of(
                "tencent_maps_configured", "google_maps_configured", "amap_maps_configured", "xhs_configured",
                "secret_updates_enabled", "llm_active_provider"
        );
        for (String key : publicKeys) {
            if (raw.containsKey(key)) result.put(key, raw.get(key));
        }

        Object providersValue = raw.get("llm_providers");
        if (providersValue instanceof List<?> providers) {
            List<Map<String, Object>> safeProviders = providers.stream()
                    .filter(Map.class::isInstance)
                    .map(Map.class::cast)
                    .map(provider -> {
                        Map<String, Object> safe = new LinkedHashMap<>();
                        for (String key : List.of("key", "name", "model", "configured", "active")) {
                            if (provider.containsKey(key)) safe.put(key, provider.get(key));
                        }
                        return safe;
                    })
                    .toList();
            result.put("llm_providers", safeProviders);
        } else {
            result.put("llm_providers", List.of());
        }
        return result;
    }
}
