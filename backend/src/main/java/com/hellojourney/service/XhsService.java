package com.hellojourney.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hellojourney.config.AppSettings;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class XhsService {
    private final AppSettings appSettings;
    private final ObjectMapper objectMapper;
    private final LlmService llmService;
    private final MapDispatcher mapDispatcher;
    private final OkHttpClient httpClient;

    /** 命中缓存的有效期：同城同关键词 6 小时内直接复用，避免重复抓取触发风控 */
    private static final long CACHE_TTL_MS = TimeUnit.HOURS.toMillis(6);

    private final Map<String, CacheEntry> attractionCache = new ConcurrentHashMap<>();

    /** 景点攻略笔记：列表 30 分钟、详情 2 小时（笔记内容变化慢，但列表需要新鲜度） */
    private static final long NOTE_LIST_TTL_MS = TimeUnit.MINUTES.toMillis(30);
    /** 空结果只缓存 2 分钟：小红书偶尔限流返回空列表，缓存 30 分钟会让「重新获取」永远拿旧空结果 */
    private static final long NOTE_LIST_EMPTY_TTL_MS = TimeUnit.MINUTES.toMillis(2);
    private static final long NOTE_DETAIL_TTL_MS = TimeUnit.HOURS.toMillis(2);
    private static final int MAX_GUIDE_NOTES = 12;
    /** 攻略快照：7 天内直接回放、不再请求小红书；30 天内还能作为风控时的兜底 */
    private static final long NOTE_SNAPSHOT_FRESH_MS = TimeUnit.DAYS.toMillis(7);
    private static final long NOTE_SNAPSHOT_MAX_AGE_MS = TimeUnit.DAYS.toMillis(30);

    /** 小红书搜索是限流重灾区：所有攻略搜索全局串行 + 最小 1.2s 间隔，防止一次开多个抽屉把账号打进风控 */
    private static final Object GUIDE_SEARCH_LOCK = new Object();
    private static final long MIN_GUIDE_SEARCH_INTERVAL_MS = 1200L;
    private static volatile long lastGuideSearchAt = 0L;
    /** 踩到 461 风控后先冷却 10 分钟：继续重试只会把风险分刷得更高，期间直接走本地快照/报错 */
    private static final long GUIDE_BLOCK_COOLDOWN_MS = TimeUnit.MINUTES.toMillis(10);
    private static volatile long guideSearchBlockedUntil = 0L;

    private final Map<String, NoteListEntry> noteListCache = new ConcurrentHashMap<>();
    private final Map<String, NoteDetailEntry> noteDetailCache = new ConcurrentHashMap<>();

    /** 笔记评论：热门 5 条，缓存 1 小时 */
    private static final long NOTE_COMMENTS_TTL_MS = TimeUnit.HOURS.toMillis(1);
    private static final int MAX_GUIDE_COMMENTS = 5;
    private final Map<String, CommentEntry> commentCache = new ConcurrentHashMap<>();

    /** 景点检索缓存条目 */
    private static final class CacheEntry {
        private final String text;
        private final long expiresAt;

        CacheEntry(String text, long expiresAt) {
            this.text = text;
            this.expiresAt = expiresAt;
        }

        boolean isAlive() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    public XhsService(AppSettings appSettings, ObjectMapper objectMapper, LlmService llmService, MapDispatcher mapDispatcher) {
        this.appSettings = appSettings;
        this.objectMapper = objectMapper;
        this.llmService = llmService;
        this.mapDispatcher = mapDispatcher;
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                // 整次调用总预算：避免重定向/慢响应把抓取线程钉死
                .callTimeout(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();
    }

    public static class XhsCookieExpiredError extends RuntimeException {
        public XhsCookieExpiredError(String message) {
            super(message);
        }
    }

    private record NoteListEntry(List<Map<String, Object>> items, long expiresAt) {
        boolean isAlive() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    private record NoteDetailEntry(Map<String, Object> detail, long expiresAt) {
        boolean isAlive() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    private record CommentEntry(List<Map<String, Object>> items, long expiresAt) {
        boolean isAlive() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    /** 抓取失败（网络/页面结构/风控页），与 Cookie 失效区分，便于上层给出不同提示 */
    public static class XhsFetchError extends RuntimeException {
        public XhsFetchError(String message) {
            super(message);
        }

        public XhsFetchError(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public String normalizeXhsCookie(String cookie) {
        if (cookie == null) return "";
        String normalized = cookie.trim();
        if (normalized.isEmpty()) return normalized;
        if (normalized.length() >= 2 && normalized.charAt(0) == normalized.charAt(normalized.length() - 1)
                && (normalized.charAt(0) == '\'' || normalized.charAt(0) == '"')) {
            normalized = normalized.substring(1, normalized.length() - 1).trim();
        }
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            try {
                List<Map<String, String>> items = objectMapper.readValue(normalized,
                        objectMapper.getTypeFactory().constructCollectionType(List.class, Map.class));
                List<String> pairs = new ArrayList<>();
                for (Map<String, String> item : items) {
                    String name = item.getOrDefault("name", "").trim();
                    String value = item.getOrDefault("value", "").trim();
                    if (!name.isEmpty()) pairs.add(name + "=" + value);
                }
                if (!pairs.isEmpty()) return String.join("; ", pairs);
            } catch (Exception ignored) {}
        }
        return normalized;
    }

    private Map<String, String> transCookies(String cookiesStr) {
        Map<String, String> ck = new LinkedHashMap<>();
        String sep = cookiesStr.contains("; ") ? "; " : ";";
        for (String item : cookiesStr.split(sep)) {
            String[] parts = item.split("=", 2);
            if (parts.length == 2) {
                ck.put(parts[0].trim(), parts[1].trim());
            }
        }
        return ck;
    }

    private String buildCookieHeader() {
        return buildCookieHeader(appSettings.getXhsCookie());
    }

    private String buildCookieHeader(String rawCookie) {
        String cookieStr = normalizeXhsCookie(rawCookie);
        if (cookieStr.isEmpty()) return "";
        Map<String, String> cookies = transCookies(cookieStr);
        StringBuilder sb = new StringBuilder();
        cookies.forEach((k, v) -> sb.append(k).append("=").append(v).append("; "));
        return sb.toString();
    }

    private Request.Builder basePageRequest(String url) {
        return new Request.Builder()
                .url(url)
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/148.0.0.0 Safari/537.36")
                .addHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
                .addHeader("Accept-Language", "zh-CN,zh;q=0.9")
                .addHeader("Cache-Control", "no-cache")
                .addHeader("Pragma", "no-cache")
                .get();
    }

    private JsonNode fetchSsrPage(String url) throws IOException {
        return fetchSsrPage(url, buildCookieHeader());
    }

    private JsonNode fetchSsrPage(String url, String cookieHeader) throws IOException {
        if (cookieHeader == null || cookieHeader.isEmpty()) {
            throw new XhsCookieExpiredError("小红书 Cookie 未配置");
        }

        Request request = basePageRequest(url)
                .addHeader("Cookie", cookieHeader)
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            String finalUrl = response.request().url().toString();
            if (finalUrl.contains("login") || finalUrl.contains("login_url")) {
                throw new XhsCookieExpiredError("小红书 Cookie 已失效，页面跳转到了登录页");
            }
            if (!response.isSuccessful()) {
                throw new XhsFetchError("小红书页面返回 HTTP " + response.code());
            }

            String contentType = response.header("Content-Type", "");
            if (!contentType.isEmpty() && !contentType.toLowerCase().contains("html")) {
                throw new XhsFetchError("小红书返回了非 HTML 内容: " + contentType);
            }

            String html = response.body() != null ? response.body().string() : "";
            JsonNode state = extractInitialState(html);
            if (state == null) {
                if (html.contains("login")) {
                    throw new XhsCookieExpiredError("小红书 Cookie 已失效或页面未正常加载");
                }
                throw new XhsFetchError("未能从小红书页面提取到 INITIAL_STATE 数据");
            }
            return state;
        }
    }

    /**
     * 从 SSR 页面里提取 window.__INITIAL_STATE__。
     * 用括号配平替代原来的非贪婪正则：页面结构小幅调整（尾随多条赋值、压缩格式变化）也不会失配。
     *
     * <p>包级可见是为了单测：真实页面里的 JS 字面量（new Map([])、undefined）必须能被清洗。</p>
     */
    JsonNode extractInitialState(String html) {
        if (html == null || html.isEmpty()) return null;

        int marker = html.indexOf("__INITIAL_STATE__");
        if (marker < 0) {
            log.warn("[XHS_SSR] 页面里找不到 __INITIAL_STATE__（htmlLength={}）", html.length());
            return null;
        }

        int start = html.indexOf('{', marker);
        if (start < 0) return null;

        int depth = 0;
        boolean inString = false;
        boolean escaped = false;

        for (int i = start; i < html.length(); i++) {
            char c = html.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    String json = sanitizeJsLiterals(html.substring(start, i + 1));
                    try {
                        return objectMapper.readTree(json);
                    } catch (Exception e) {
                        log.warn("[XHS_SSR] INITIAL_STATE 解析失败: {}（htmlLength={}）", e.getMessage(), html.length());
                        return null;
                    }
                }
            }
        }
        log.warn("[XHS_SSR] INITIAL_STATE 大括号未闭合（htmlLength={}）", html.length());
        return null;
    }

    /**
     * 把 SSR 页面里的 JS 字面量改成合法 JSON。
     *
     * <p>小红书的 __INITIAL_STATE__ 是 JS 对象而不是纯 JSON：早期只有零散的
     * {@code undefined}，2026-11 起又插入了 {@code new Map([])}（例如
     * {@code "AiNoteDetailStore":{"noteDetailMap":new Map([])}}），Jackson 一遇到
     * {@code new} 就抛 Unrecognized token，整页解析失败——上层会误报成"Cookie 已被
     * 登录跳转"，于是看起来像 cookie 失效。这里把它们替换成等价的 JSON 结构。</p>
     */
    private String sanitizeJsLiterals(String js) {
        String result = replaceJsConstructor(js, "new Map", "{}");
        result = replaceJsConstructor(result, "new Set", "[]");
        return result
                .replaceAll("([:\\[,])undefined", "$1null")
                .replaceAll("([:\\[,])NaN", "$1null")
                .replaceAll("([:\\[,])-?Infinity", "$1null");
    }

    /** 把 {@code new Xxx(...)} 整体替换掉，括号配平支持嵌套参数。 */
    private String replaceJsConstructor(String source, String prefix, String replacement) {
        StringBuilder out = new StringBuilder(source.length());
        int index = 0;
        while (true) {
            int at = source.indexOf(prefix, index);
            if (at < 0) {
                out.append(source, index, source.length());
                return out.toString();
            }
            int open = source.indexOf('(', at + prefix.length());
            if (open < 0 || !source.substring(at + prefix.length(), open).isBlank()) {
                out.append(source, index, at + prefix.length());
                index = at + prefix.length();
                continue;
            }
            int depth = 0;
            char quote = 0;
            boolean esc = false;
            int close = -1;
            for (int i = open; i < source.length(); i++) {
                char c = source.charAt(i);
                if (quote != 0) {
                    if (esc) {
                        esc = false;
                    } else if (c == '\\') {
                        esc = true;
                    } else if (c == quote) {
                        quote = 0;
                    }
                    continue;
                }
                if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        close = i;
                        break;
                    }
                }
            }
            if (close < 0) {
                out.append(source, index, source.length());
                return out.toString();
            }
            out.append(source, index, at).append(replacement);
            index = close + 1;
        }
    }

    private JsonNode searchNotes(String keyword, int page, int sortType, int pageSize) throws IOException {
        // 优先走签名边车：小红书的搜索结果已不由 SSR 页面下发，只有签名接口能拿到数据。
        JsonNode proxied = proxySearch(keyword, page);
        if (proxied != null) {
            return proxied;
        }

        String encodedKeyword = URLEncoder.encode(keyword, StandardCharsets.UTF_8);
        String sort = sortType == 1 ? "time_descending"
                : sortType == 2 ? "popularity_descending"
                : "general";
        String url = "https://www.xiaohongshu.com/search_result?keyword=" + encodedKeyword
                + "&type=51&page=" + page + "&sort=" + sort + "&page_size=" + pageSize;

        log.info("[XHS_SSR] 搜索小红书页面: {}", url);
        JsonNode state = fetchSsrPage(url);

        JsonNode searchNode = state.path("search");
        JsonNode noteItems = searchNode.path("notes").path("noteList");
        if (noteItems.isMissingNode() || !noteItems.isArray()) {
            noteItems = searchNode.path("note").path("noteList");
        }

        ArrayNode items = objectMapper.createArrayNode();
        if (noteItems.isArray()) {
            for (JsonNode item : noteItems) {
                ObjectNode apiItem = objectMapper.createObjectNode();
                String noteId = item.path("noteId").asText("");
                if (noteId.isEmpty()) noteId = item.path("id").asText("");

                apiItem.put("id", noteId);
                apiItem.put("model_type", "note");
                apiItem.put("xsec_token", item.path("xsecToken").asText(""));

                ObjectNode noteCard = objectMapper.createObjectNode();
                noteCard.put("display_title", item.path("displayTitle").asText(""));
                noteCard.put("desc", item.path("desc").asText(""));

                JsonNode cover = item.path("cover");
                if (!cover.isMissingNode()) {
                    ArrayNode imageList = objectMapper.createArrayNode();
                    ObjectNode img = objectMapper.createObjectNode();
                    img.put("url", cover.path("url").asText(""));
                    img.put("url_default", cover.path("urlDefault").asText(""));
                    imageList.add(img);
                    noteCard.set("image_list", imageList);
                }

                apiItem.set("note_card", noteCard);
                items.add(apiItem);
            }
        }

        ObjectNode result = objectMapper.createObjectNode();
        result.put("success", true);
        ObjectNode data = objectMapper.createObjectNode();
        data.set("items", items);
        data.put("has_more", searchNode.path("hasMore").asBoolean(false));
        result.set("data", data);

        log.info("[XHS_SSR] 搜索到 {} 条笔记", items.size());
        return result;
    }

    // ------------------------------------------------------------------
    // 签名边车（XHS_SERVICE_URL）：小红书内容获取的新通道
    // ------------------------------------------------------------------

    private String xhsServiceUrl() {
        try {
            String url = appSettings.getXhsServiceUrl();
            return url == null ? "" : url.trim().replaceAll("/+$", "");
        } catch (RuntimeException exception) {
            return "";
        }
    }

    /** 走边车搜索；未配置或不可用时返回 null，让调用方退回 SSR。 */
    private JsonNode proxySearch(String keyword, int page) {
        String base = xhsServiceUrl();
        if (base.isEmpty()) {
            return null;
        }
        String url = base + "/raw/search?keyword=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8)
                + "&page=" + page;
        JsonNode json = fetchJsonOrNull(url, "搜索");
        if (json == null) {
            return null;
        }
        assertProxySuccess(json, "搜索");
        log.info("[XHS_PROXY] 搜索到 {} 条笔记: {}",
                json.path("data").path("items").size(), keyword);
        return json;
    }

    private JsonNode proxyNoteDetail(String noteId, String xsecToken) {
        String base = xhsServiceUrl();
        if (base.isEmpty() || noteId == null || noteId.isBlank()) {
            return null;
        }
        String url = base + "/raw/note?id=" + URLEncoder.encode(noteId, StandardCharsets.UTF_8)
                + "&token=" + URLEncoder.encode(xsecToken == null ? "" : xsecToken, StandardCharsets.UTF_8);
        JsonNode json = fetchJsonOrNull(url, "笔记详情");
        if (json == null) {
            return null;
        }
        assertProxySuccess(json, "笔记详情");
        return json;
    }

    private JsonNode fetchJsonOrNull(String url, String what) {
        try {
            Request request = new Request.Builder()
                    .url(url)
                    .addHeader("Accept", "application/json")
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                if (response.code() == 461) {
                    // 小红书的搜索风控：461 + 空列表，退回 SSR 也拿不到数据，直接给上层可读错误
                    throw new XhsFetchError("小红书" + what + "被风控限制（HTTP 461），需要等几分钟或更新 Cookie");
                }
                if (!response.isSuccessful() || response.body() == null) {
                    log.warn("[XHS_PROXY] {}失败 HTTP {}", what, response.code());
                    return null;
                }
                return objectMapper.readTree(response.body().string());
            }
        } catch (XhsFetchError fetchError) {
            throw fetchError;
        } catch (Exception exception) {
            log.warn("[XHS_PROXY] {}异常，退回 SSR: {}", what, exception.getMessage());
            return null;
        }
    }

    /**
     * 边车把小红书的真实错误码透传上来：300011 是风控/登录态失效，值得让用户换 cookie；
     * 其他错误按普通抓取失败处理。
     */
    private void assertProxySuccess(JsonNode json, String what) {
        if (json.path("httpStatus").asInt(200) == 461) {
            throw new XhsFetchError("小红书" + what + "被风控限制（HTTP 461），需要等几分钟或更新 Cookie");
        }
        if (json.path("success").asBoolean(false)) {
            return;
        }
        long code = json.path("code").asLong(0);
        String message = json.path("msg").asText("");
        // -100 / 「登录已过期」是小程序侧登录态过期的标准返回；300011 是网页侧风控
        if (code == 300011L || code == -100L
                || message.contains("风控") || message.contains("登录") || message.contains("过期")) {
            throw new XhsCookieExpiredError("小红书登录态已过期（code=" + code + "），请重新登录后复制 Cookie");
        }
        throw new XhsFetchError("小红书" + what + "失败（code=" + code + "）：" + message);
    }

    private JsonNode getNoteDetail(String noteId, String xsecToken) throws IOException {
        JsonNode proxied = proxyNoteDetail(noteId, xsecToken);
        if (proxied != null) {
            return proxied;
        }

        String url = "https://www.xiaohongshu.com/explore/" + noteId;
        if (xsecToken != null && !xsecToken.isEmpty()) {
            url += "?xsec_token=" + xsecToken + "&xsec_source=pc_search";
        }

        log.info("[XHS_SSR] 获取笔记详情: {}", url);
        JsonNode state = fetchSsrPage(url);

        JsonNode noteDetailMap = state.path("note").path("noteDetailMap");
        JsonNode noteDetail = noteDetailMap.path(noteId).path("note");
        if (noteDetail.isMissingNode()) {
            Iterator<String> fieldNames = noteDetailMap.fieldNames();
            if (fieldNames.hasNext()) {
                noteDetail = noteDetailMap.path(fieldNames.next()).path("note");
            }
        }

        ObjectNode noteCard = objectMapper.createObjectNode();
        noteCard.put("display_title", noteDetail.path("title").asText(""));
        noteCard.put("desc", noteDetail.path("desc").asText(""));

        JsonNode imageList = noteDetail.path("imageList");
        ArrayNode apiImageList = objectMapper.createArrayNode();
        if (imageList.isArray()) {
            for (JsonNode img : imageList) {
                ObjectNode apiImg = objectMapper.createObjectNode();
                String imgUrl = img.path("urlDefault").asText("");
                if (imgUrl.isEmpty()) imgUrl = img.path("url").asText("");
                apiImg.put("url_default", imgUrl);
                apiImg.put("url", imgUrl);

                ArrayNode infoList = objectMapper.createArrayNode();
                ObjectNode thumb = objectMapper.createObjectNode();
                thumb.put("url", img.path("traceId").asText("").isEmpty()
                        ? imgUrl : img.path("url").asText(""));
                infoList.add(thumb);
                apiImg.set("info_list", infoList);

                apiImageList.add(apiImg);
            }
        }
        noteCard.set("image_list", apiImageList);

        ObjectNode apiItem = objectMapper.createObjectNode();
        apiItem.set("note_card", noteCard);

        ArrayNode items = objectMapper.createArrayNode();
        items.add(apiItem);

        ObjectNode result = objectMapper.createObjectNode();
        ObjectNode data = objectMapper.createObjectNode();
        data.set("items", items);
        result.set("data", data);

        return result;
    }

    public String searchXhsAttractions(String city, String keywords, String language) {
        String lang = (language == null ? "zh" : language).trim().toLowerCase().split("-")[0];
        String cacheKey = city + "|" + keywords + "|" + lang;

        CacheEntry cached = attractionCache.get(cacheKey);
        if (cached != null && cached.isAlive()) {
            log.info("[XHS_SERVICE] 命中缓存: {} {} ({})", city, keywords, lang);
            return cached.text;
        }

        log.info("[XHS_SERVICE] 正在呼叫小红书 API 搜索: {} {}", city, keywords);
        String query = city + " " + keywords + " 旅游 景点攻略";

        String combinedText;
        try {
            JsonNode resJson = searchNotes(query, 1, 0, 20);
            JsonNode items = resJson.path("data").path("items");
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (JsonNode note : items) {
                if (count >= 4) break;
                if (!"note".equals(note.path("model_type").asText(""))) continue;
                JsonNode noteCard = note.path("note_card");
                String title = noteCard.path("display_title").asText("");
                String desc = "";
                try {
                    String noteId = note.path("id").asText("");
                    String xsecToken = note.path("xsec_token").asText("");
                    if (!noteId.isEmpty()) {
                        JsonNode detailRes = getNoteDetail(noteId, xsecToken);
                        JsonNode detailItems = detailRes.path("data").path("items");
                        if (detailItems.isArray() && !detailItems.isEmpty()) {
                            desc = detailItems.get(0).path("note_card").path("desc").asText("");
                        }
                    }
                } catch (Exception ignored) {}

                count++;
                sb.append("\n笔记").append(count).append(":\n标题: ").append(title).append("\n正文内容: ").append(desc).append("\n");
            }
            combinedText = sb.toString();
        } catch (XhsCookieExpiredError e) {
            throw e;
        } catch (XhsFetchError e) {
            throw e;
        } catch (Exception e) {
            // 区分「Cookie 失效」与「抓取失败」：前者需要用户更新 Cookie，后者只是本次抓取失败
            log.error("小红书接口抓取失败: {}", e.getMessage());
            throw new XhsFetchError("小红书抓取失败: " + e.getMessage(), e);
        }

        if (combinedText.isEmpty()) {
            return "未在小红书检索到关于 " + city + " " + keywords + " 的内容。";
        }

        log.info("[XHS_SERVICE] 正在调用内联模型提纯小红书游记参数...");

        Map<String, String> langNames = Map.of("en", "English", "ja", "Japanese", "ko", "Korean", "fr", "French", "de", "German", "es", "Spanish");
        String translationInstruction = "";
        if (!"zh".equals(lang) && langNames.containsKey(lang)) {
            String targetLang = langNames.get(lang);
            translationInstruction = "\n**极其重要的翻译要求:**\n目标语言为 " + targetLang + "。你必须将提取结果中的 \"name\", \"reason\", \"reservation_tips\" 字段的内容翻译为 " + targetLang + "。\n"
                    + "- \"name\" 字段使用目标语言 " + targetLang + " 的景点名称。\n"
                    + "- \"reason\" 和 \"reservation_tips\" 也必须翻译为 " + targetLang + "。\n"
                    + "- \"duration\" 和 \"reservation_required\" 保持原始数值/布尔值不变。\n"
                    + "- **注意**: \"name_zh\" 必须始终保持简体中文名称，\"name_en\" 必须始终保持英文名称，不受目标语言影响！\n"
                    + "- 严格保持 JSON schema 格式不变！\n";
        }

        String extractPrompt = "请从以下真实的素人小红书打卡游记中，提纯出真实存在的【游玩景点】。\n"
                + "要求返回严格的 JSON 数组格式(哪怕只提取到了1个)，切勿返回除了JSON以外的任何冗余 markdown 文字！\n"
                + translationInstruction + "\n"
                + "数组中每个对象必须包含以下字段:\n"
                + "\"name\": 景点官方名称\n"
                + "\"name_zh\": 景点的中文简体名称\n"
                + "\"name_en\": 景点的英文名称\n"
                + "\"reason\": 小红书用户的真实评价/避坑指南\n"
                + "\"duration\": 游玩时长(数字, 分钟)\n"
                + "\"reservation_required\": 是否需要提前预约(布尔值)\n"
                + "\"reservation_tips\": 预约相关提示(字符串)\n\n"
                + "游记杂文内容如下:\n" + combinedText + "\n\n"
                + "JSON 返回示例:\n"
                + "[\n"
                + "  {\"name\": \"故宫博物院\", \"name_zh\": \"故宫博物院\", \"name_en\": \"The Palace Museum\", \"reason\": \"必去打卡，建议走中轴线。\", \"duration\": 240, \"reservation_required\": true, \"reservation_tips\": \"需要提前7天在故宫官网预约\"},\n"
                + "  {\"name\": \"老君山金顶\", \"name_zh\": \"老君山金顶\", \"name_en\": \"Laojun Mountain Golden Summit\", \"reason\": \"网红打卡点\", \"duration\": 180, \"reservation_required\": false, \"reservation_tips\": \"\"}\n"
                + "]";

        try {
            List<Map<String, String>> messages = List.of(Map.of("role", "user", "content", extractPrompt));
            String content = llmService.chat(messages, 0.1, 4000);

            String jsonStr = content;
            if (content.contains("[")) {
                int start = content.indexOf("[");
                int end = content.lastIndexOf("]");
                if (end > start) jsonStr = content.substring(start, end + 1);
            }

            List<Map<String, Object>> extracted = objectMapper.readValue(jsonStr,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, Map.class));

            StringBuilder finalResult = new StringBuilder("这是小红书热门精选游记的提取结果，附带确切坐标（图片由前端单独搜索获取）：\n");
            for (Map<String, Object> item : extracted) {
                String name = Objects.toString(item.get("name"), "").trim();
                if (name.isEmpty()) continue;
                String nameZh = Objects.toString(item.get("name_zh"), name).trim();
                String nameEn = Objects.toString(item.get("name_en"), name).trim();
                Map<String, Double> loc = mapDispatcher.geocodeUnified(name, city, nameZh, nameEn);
                item.put("location", loc);
                finalResult.append(objectMapper.writeValueAsString(item)).append("\n");
            }
            log.info("[XHS_SERVICE] 小红书数据挖掘完毕，已装载进上下文。");
            String text = finalResult.toString();
            attractionCache.put(cacheKey, new CacheEntry(text, System.currentTimeMillis() + CACHE_TTL_MS));
            return text;
        } catch (Exception e) {
            log.error("大模型提纯小红书数据异常: {}", e.getMessage());
            return "尝试提取小红书结构化数据失败，降级回常规处理。";
        }
    }

    /**
     * 用给定的 Cookie 试抓一次小红书页面，供设置页「校验 Cookie」使用（不会写入配置）。
     *
     * @return {valid: boolean, message: String}
     */
    public Map<String, Object> validateCookie(String rawCookie) {
        String cookie = normalizeXhsCookie(rawCookie);
        Map<String, Object> result = new LinkedHashMap<>();

        if (cookie.isEmpty()) {
            result.put("valid", false);
            result.put("message", "Cookie 为空，请先从浏览器请求头完整复制");
            return result;
        }
        if (!cookie.contains("web_session")) {
            result.put("valid", false);
            result.put("message", "Cookie 缺少 web_session 字段：请确认已登录小红书后，复制请求头里的完整 Cookie");
            return result;
        }

        try {
            fetchSsrPage("https://www.xiaohongshu.com/explore", buildCookieHeader(cookie));
            result.put("valid", true);
            result.put("message", "Cookie 有效，已成功读取小红书页面");
        } catch (XhsCookieExpiredError e) {
            result.put("valid", false);
            result.put("message", e.getMessage());
        } catch (Exception e) {
            result.put("valid", false);
            result.put("message", "校验失败: " + e.getMessage());
        }
        return result;
    }

    public String getPhotoFromXhs(String keyword) {
        try {
            JsonNode resJson = searchNotes(keyword, 1, 0, 20);
            JsonNode items = resJson.path("data").path("items");
            String targetNoteId = null;
            String targetXsecToken = "";
            for (JsonNode note : items) {
                if ("note".equals(note.path("model_type").asText(""))) {
                    targetNoteId = note.path("id").asText("");
                    targetXsecToken = note.path("xsec_token").asText("");
                    break;
                }
            }
            if (targetNoteId == null || targetNoteId.isEmpty()) return "";

            try {
                JsonNode detailRes = getNoteDetail(targetNoteId, targetXsecToken);
                JsonNode detailItems = detailRes.path("data").path("items");
                if (detailItems.isArray() && !detailItems.isEmpty()) {
                    JsonNode imageList = detailItems.get(0).path("note_card").path("image_list");
                    if (imageList.isArray() && !imageList.isEmpty()) {
                        JsonNode firstImg = imageList.get(0);
                        JsonNode infoList = firstImg.path("info_list");
                        if (infoList.size() > 1) return infoList.get(1).path("url").asText("");
                        if (!infoList.isEmpty()) return infoList.get(0).path("url").asText("");
                        String urlDefault = firstImg.path("url_default").asText("");
                        if (!urlDefault.isEmpty()) return urlDefault;
                        return firstImg.path("url").asText("");
                    }
                }
            } catch (Exception ignored) {}
        } catch (Exception e) {
            log.error("小红书单图抓取失败 ({}): {}", keyword, e.getMessage());
        }
        return "";
    }

    // ------------------------------------------------------------------
    // 景点攻略：结果页点开景点卡片时，展示小红书真实笔记（图 / 标题 / 正文摘要 / 作者）
    // ------------------------------------------------------------------

    /**
     * 按「城市 + 景点」搜小红书笔记，给结果页的景点攻略抽屉用。
     *
     * <p>返回的 cover 是小红书 CDN 直链（带 Referer 校验），前端必须走
     * {@code /api/poi/xhs-image?url=} 代理加载，不能直接当 img src。</p>
     */
    public List<Map<String, Object>> searchAttractionNotes(String name, String city) {
        return searchAttractionNotes(name, city, false);
    }

    /**
     * @param refresh 用户点「重新获取」时传 true：跳过内存/磁盘缓存，真的去问小红书一次
     */
    public List<Map<String, Object>> searchAttractionNotes(String name, String city, boolean refresh) {
        String attraction = name == null ? "" : name.trim();
        String cityName = city == null ? "" : city.trim();
        if (attraction.isEmpty()) {
            return List.of();
        }

        String cacheKey = cityName + "|" + attraction;
        if (!refresh) {
            NoteListEntry cached = noteListCache.get(cacheKey);
            if (cached != null && cached.isAlive()) {
                log.info("[XHS_GUIDE] 命中笔记列表缓存: {}", cacheKey);
                return cached.items();
            }
            // 7 天内的本地快照直接回放：一个景点只搜一次，之后彻底不再请求小红书
            SavedNotes fresh = loadSnapshot(cacheKey);
            if (fresh != null && isSnapshotFresh(fresh)) {
                noteListCache.put(cacheKey, new NoteListEntry(fresh.items(),
                        System.currentTimeMillis() + NOTE_LIST_TTL_MS));
                log.info("[XHS_GUIDE] 使用本地快照（未请求小红书）: {} 条 {}", fresh.items().size(), cacheKey);
                return fresh.items();
            }
        }

        SavedNotes snapshot = loadSnapshot(cacheKey);
        String keyword = (cityName.isEmpty() ? "" : cityName + " ") + attraction + " 攻略";
        if (System.currentTimeMillis() < guideSearchBlockedUntil) {
            if (snapshot != null && !snapshot.items().isEmpty()) {
                return snapshot.items();
            }
            throw new XhsFetchError("小红书搜索处于风控冷却期，请稍后再试或更新 Cookie");
        }
        log.info("[XHS_GUIDE] 搜索景点笔记: {}", keyword);

        List<Map<String, Object>> items = new ArrayList<>();
        try {
            // 关键词逐步放宽：先「城市+景点+攻略」，空了再试「景点」本身。
            // 小红书对长关键词偶尔搜不到，但对裸景点名一般有结果。
            JsonNode resJson = searchNotesThrottled(keyword);
            items.addAll(mapNoteItems(resJson));
            if (items.isEmpty() && !attraction.equals(keyword)) {
                JsonNode retry = searchNotesThrottled(attraction);
                items.addAll(mapNoteItems(retry));
            }
        } catch (XhsCookieExpiredError e) {
            throw e;
        } catch (XhsFetchError e) {
            if (e.getMessage() != null && e.getMessage().contains("461")) {
                guideSearchBlockedUntil = System.currentTimeMillis() + GUIDE_BLOCK_COOLDOWN_MS;
                log.warn("[XHS_GUIDE] 触发小红书 461 风控，攻略搜索冷却 10 分钟");
            }
            // 搜索被风控时，先看有没有上次成功抓到的本地快照；有就照常展示，没有才把错误抛给前端。
            if (snapshot != null && !snapshot.items().isEmpty()) {
                log.info("[XHS_GUIDE] 搜索受限，使用本地快照 {} 条: {}", snapshot.items().size(), cacheKey);
                noteListCache.put(cacheKey, new NoteListEntry(snapshot.items(),
                        System.currentTimeMillis() + NOTE_LIST_EMPTY_TTL_MS));
                return snapshot.items();
            }
            throw e;
        } catch (Exception e) {
            log.warn("[XHS_GUIDE] 景点笔记抓取失败: {} ({})", attraction, e.getMessage());
            throw new XhsFetchError("小红书笔记抓取失败: " + e.getMessage(), e);
        }

        List<Map<String, Object>> result = List.copyOf(items);
        if (!result.isEmpty()) {
            persistNotes(cacheKey, result);
        } else if (snapshot != null && !snapshot.items().isEmpty()) {
            // 搜索「成功但没结果」时也可能是风控：用上次成功抓到的本地快照兜底，
            // 用户至少还能看到这个景点之前的内容，而不是一个空抽屉。
            log.info("[XHS_GUIDE] 搜索为空，使用本地快照 {} 条: {}", snapshot.items().size(), cacheKey);
            result = snapshot.items();
        }
        long ttl = result.isEmpty() ? NOTE_LIST_EMPTY_TTL_MS : NOTE_LIST_TTL_MS;
        noteListCache.put(cacheKey, new NoteListEntry(result, System.currentTimeMillis() + ttl));
        log.info("[XHS_GUIDE] 景点笔记 {} 条: {}", result.size(), cacheKey);
        return result;
    }

    /** 攻略快照文件：与 trip_tasks 同级，放在 data/xhs_guides 下，服务器重启后仍可用。 */
    private Path guideCacheFile(String key) {
        String safeName = key.replaceAll("[^\\p{L}\\p{N}]+", "_");
        return Path.of(appSettings.getTasks().getDataDir()).toAbsolutePath()
                .getParent().resolve("xhs_guides").resolve(safeName + ".json");
    }

    private void persistNotes(String key, List<Map<String, Object>> items) {
        try {
            Path file = guideCacheFile(key);
            Files.createDirectories(file.getParent());
            ObjectNode root = objectMapper.createObjectNode();
            root.put("savedAt", System.currentTimeMillis());
            root.set("items", objectMapper.valueToTree(items));
            Files.writeString(file, objectMapper.writeValueAsString(root), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            log.warn("[XHS_GUIDE] 笔记快照写入失败: {}", exception.getMessage());
        }
    }

    /** 读取磁盘快照；文件不存在/超过 30 天/内容为空都返回 null。 */
    private SavedNotes loadSnapshot(String key) {
        try {
            Path file = guideCacheFile(key);
            if (!Files.exists(file)) {
                return null;
            }
            JsonNode root = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            long savedAt = root.path("savedAt").asLong(0L);
            if (savedAt <= 0 || System.currentTimeMillis() - savedAt > NOTE_SNAPSHOT_MAX_AGE_MS) {
                return null;
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode node : root.path("items")) {
                Map<String, Object> item = new LinkedHashMap<>();
                for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                    Map.Entry<String, JsonNode> entry = it.next();
                    item.put(entry.getKey(), objectMapper.convertValue(entry.getValue(), Object.class));
                }
                items.add(item);
            }
            return items.isEmpty() ? null : new SavedNotes(items, savedAt);
        } catch (Exception exception) {
            log.warn("[XHS_GUIDE] 笔记快照读取失败: {}", exception.getMessage());
            return null;
        }
    }

    private boolean isSnapshotFresh(SavedNotes snapshot) {
        return snapshot.savedAt() > 0
                && System.currentTimeMillis() - snapshot.savedAt() <= NOTE_SNAPSHOT_FRESH_MS;
    }

    private record SavedNotes(List<Map<String, Object>> items, long savedAt) {
    }

    /** 用户更新 Cookie 后调用：清掉风控冷却，允许立刻重试一次。 */
    public void resetGuideSearchCooldown() {
        guideSearchBlockedUntil = 0L;
    }

    /** 把小红书搜索响应解析成攻略卡片列表（单个 note_card 解析逻辑独立出来，方便两轮关键词复用）。 */
    private List<Map<String, Object>> mapNoteItems(JsonNode resJson) {
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode note : resJson.path("data").path("items")) {
            if (items.size() >= MAX_GUIDE_NOTES) {
                break;
            }
            String noteId = note.path("id").asText("");
            if (noteId.isEmpty() || !seen.add(noteId)) {
                continue;
            }
            JsonNode card = note.path("note_card");
            String cover = firstImageUrl(card);
            if (cover.isEmpty()) {
                continue;
            }
            String title = firstNonBlank(card.path("display_title").asText(""), card.path("title").asText(""));
            String desc = card.path("desc").asText("");

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", noteId);
            item.put("title", title.isEmpty() ? shorten(desc, 26) : shorten(title, 60));
            item.put("desc", shorten(desc, 160));
            item.put("cover", cover);
            item.put("author", card.path("user").path("nickname").asText(""));
            item.put("likes", card.path("interact_info").path("liked_count").asText(""));
            item.put("note_type", card.path("type").asText(""));
            item.put("xsec_token", note.path("xsec_token").asText(""));
            item.put("note_url", "https://www.xiaohongshu.com/explore/" + noteId);
            items.add(item);
        }
        return items;
    }

    /** 全局串行 + 最小间隔的小红书搜索，避免并发抽屉把账号打进「搜索返回空」的风控。 */
    private JsonNode searchNotesThrottled(String keyword) throws IOException {
        synchronized (GUIDE_SEARCH_LOCK) {
            long waitMs = lastGuideSearchAt + MIN_GUIDE_SEARCH_INTERVAL_MS - System.currentTimeMillis();
            if (waitMs > 0) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            lastGuideSearchAt = System.currentTimeMillis();
        }
        return searchNotes(keyword, 1, 0, 20);
    }

    /** 单篇笔记详情（点开某条笔记时再拉，避免列表一次性请求 12 次详情）。 */
    public Map<String, Object> getAttractionNoteDetail(String noteId, String xsecToken) {
        String id = noteId == null ? "" : noteId.trim();
        if (id.isEmpty()) {
            return Map.of();
        }
        NoteDetailEntry cached = noteDetailCache.get(id);
        if (cached != null && cached.isAlive()) {
            return cached.detail();
        }

        JsonNode resJson;
        try {
            resJson = getNoteDetail(id, xsecToken == null ? "" : xsecToken.trim());
        } catch (IOException exception) {
            throw new XhsFetchError("小红书笔记详情抓取失败: " + exception.getMessage(), exception);
        }
        JsonNode card = resJson.path("data").path("items").path(0).path("note_card");

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", id);
        detail.put("title", shorten(firstNonBlank(card.path("title").asText(""),
                firstNonBlank(card.path("display_title").asText(""), shorten(card.path("desc").asText(""), 26))), 80));
        detail.put("desc", card.path("desc").asText(""));
        detail.put("author", card.path("user").path("nickname").asText(""));
        detail.put("likes", card.path("interact_info").path("liked_count").asText(""));
        detail.put("note_url", "https://www.xiaohongshu.com/explore/" + id);

        List<String> images = new ArrayList<>();
        for (JsonNode image : card.path("image_list")) {
            String url = image.path("url_default").asText("");
            if (url.isEmpty()) {
                url = image.path("url").asText("");
            }
            if (url.isEmpty()) {
                JsonNode infoList = image.path("info_list");
                if (infoList.isArray() && !infoList.isEmpty()) {
                    url = infoList.get(0).path("url").asText("");
                }
            }
            if (!url.isEmpty()) {
                images.add(url);
            }
        }
        detail.put("images", images);

        noteDetailCache.put(id, new NoteDetailEntry(detail, System.currentTimeMillis() + NOTE_DETAIL_TTL_MS));
        return detail;
    }

    /**
     * 笔记的热门评论（按点赞数排序取前 5 条）。
     *
     * <p>评论接口对某些笔记会返回空列表（作者关闭评论 / 笔记暂无评论），
     * 这属于正常结果，前端只展示「暂无评论」；真正的接口异常也只返回空列表，
     * 不让攻略详情因为评论拖垮。</p>
     */
    public List<Map<String, Object>> getNoteComments(String noteId, String xsecToken) {
        String id = noteId == null ? "" : noteId.trim();
        if (id.isEmpty()) {
            return List.of();
        }
        CommentEntry cached = commentCache.get(id);
        if (cached != null && cached.isAlive()) {
            return cached.items();
        }

        List<Map<String, Object>> items = new ArrayList<>();
        String base = xhsServiceUrl();
        if (!base.isEmpty()) {
            String url = base + "/comments?id=" + URLEncoder.encode(id, StandardCharsets.UTF_8)
                    + "&token=" + URLEncoder.encode(xsecToken == null ? "" : xsecToken.trim(), StandardCharsets.UTF_8);
            JsonNode json = fetchJsonOrNull(url, "评论");
            if (json != null && json.path("success").asBoolean(false)) {
                for (JsonNode comment : json.path("items")) {
                    String content = comment.path("content").asText("");
                    if (content.isBlank()) {
                        continue;
                    }
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", comment.path("id").asText(""));
                    item.put("content", shorten(content, 400));
                    item.put("author", comment.path("author").asText(""));
                    item.put("likes", comment.path("likes").asText(""));
                    items.add(item);
                }
            } else if (json != null) {
                log.info("[XHS_GUIDE] 笔记评论不可用: id={} code={} msg={}", id,
                        json.path("code").asLong(0), shorten(json.path("msg").asText(""), 80));
            }
        }

        items.sort((left, right) -> Long.compare(parseLikes(right.get("likes")), parseLikes(left.get("likes"))));
        List<Map<String, Object>> top = List.copyOf(items.subList(0, Math.min(MAX_GUIDE_COMMENTS, items.size())));
        commentCache.put(id, new CommentEntry(top, System.currentTimeMillis() + NOTE_COMMENTS_TTL_MS));
        return top;
    }

    private long parseLikes(Object value) {
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            return 0L;
        }
    }

    /** 笔记卡片的封面：优先 image_list，其次 cover 字段。 */    private String firstImageUrl(JsonNode card) {
        for (JsonNode image : card.path("image_list")) {
            String url = image.path("url_default").asText("");
            if (url.isEmpty()) {
                url = image.path("url").asText("");
            }
            if (url.isEmpty()) {
                JsonNode infoList = image.path("info_list");
                if (infoList.isArray() && !infoList.isEmpty()) {
                    url = infoList.get(0).path("url").asText("");
                }
            }
            if (!url.isEmpty()) {
                return url;
            }
        }
        String cover = card.path("cover").path("url_default").asText("");
        if (cover.isEmpty()) {
            cover = card.path("cover").path("url").asText("");
        }
        return cover;
    }

    private String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? (second == null ? "" : second) : first;
    }

    private String shorten(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String text = value.replaceAll("\\s+", " ").trim();
        return text.length() <= maxLength ? text : text.substring(0, maxLength).trim() + "…";
    }
}
