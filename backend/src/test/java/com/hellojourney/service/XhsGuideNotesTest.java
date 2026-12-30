package com.hellojourney.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hellojourney.config.AppSettings;
import com.hellojourney.service.image.XhsImageProxyService;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class XhsGuideNotesTest {
    private MockWebServer server;
    private XhsService service;
    private AppSettings settings;
    private Path dataDir;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        dataDir = Files.createTempDirectory("hj-xhs-guide-test");
        settings = new AppSettings();
        settings.setXhsServiceUrl(server.url("/").toString());
        settings.getTasks().setDataDir(dataDir.resolve("trip_tasks").toString());
        service = new XhsService(settings, new ObjectMapper(), mock(LlmService.class), mock(MapDispatcher.class));
        // 461 会触发进程级冷却，测试之间必须清掉，否则后面的用例直接走冷却分支
        service.resetGuideSearchCooldown();
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
        try (var paths = Files.walk(dataDir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响断言
                }
            });
        }
    }

    @Test
    void searchAttractionNotes_mapsSidecarNotes() {
        server.enqueue(new MockResponse().setBody("""
                {"success":true,"data":{"items":[
                  {"id":"n1","xsec_token":"tok-1","note_card":{
                    "display_title":"深圳欢乐港湾打卡攻略",
                    "desc":"摩天轮+落日+滨海步道，黄昏最美",
                    "cover":{"url_default":"https://sns-webpic-qc.xhscdn.com/a.jpg"},
                    "user":{"nickname":"旅行小林"},
                    "interact_info":{"liked_count":"1234"},
                    "type":"normal"}}
                ]}}
                """));

        List<Map<String, Object>> notes = service.searchAttractionNotes("欢乐港湾", "深圳");

        assertThat(notes).hasSize(1);
        Map<String, Object> note = notes.get(0);
        assertThat(note.get("id")).isEqualTo("n1");
        assertThat(note.get("title")).isEqualTo("深圳欢乐港湾打卡攻略");
        assertThat(note.get("cover")).isEqualTo("https://sns-webpic-qc.xhscdn.com/a.jpg");
        assertThat(note.get("author")).isEqualTo("旅行小林");
        assertThat(note.get("likes")).isEqualTo("1234");
        assertThat(note.get("note_url")).isEqualTo("https://www.xiaohongshu.com/explore/n1");
    }

    @Test
    void searchAttractionNotes_cookieExpired_throwsTypedError() {
        server.enqueue(new MockResponse().setBody("{\"success\":false,\"code\":300011,\"msg\":\"登录已过期\"}"));

        assertThatThrownBy(() -> service.searchAttractionNotes("欢乐港湾", "深圳"))
                .isInstanceOf(XhsService.XhsCookieExpiredError.class);
    }

    @Test
    void getAttractionNoteDetail_mapsImagesAndBody() {
        server.enqueue(new MockResponse().setBody("""
                {"success":true,"data":{"items":[{"note_card":{
                  "title":"欢乐港湾夜游",
                  "desc":"夜景+水秀，建议 15:30 到",
                  "user":{"nickname":"夜游人"},
                  "interact_info":{"liked_count":"88"},
                  "image_list":[
                    {"url_default":"https://sns-img-qc.xhscdn.com/1.jpg"},
                    {"url":"https://sns-img-qc.xhscdn.com/2.jpg"}
                  ]}}]}}
                """));

        Map<String, Object> detail = service.getAttractionNoteDetail("n1", "tok-1");

        assertThat(detail.get("title")).isEqualTo("欢乐港湾夜游");
        assertThat(String.valueOf(detail.get("desc"))).contains("15:30");
        assertThat(detail.get("author")).isEqualTo("夜游人");
        @SuppressWarnings("unchecked")
        List<String> images = (List<String>) detail.get("images");
        assertThat(images).containsExactly(
                "https://sns-img-qc.xhscdn.com/1.jpg",
                "https://sns-img-qc.xhscdn.com/2.jpg");
    }

    @Test
    void imageProxy_rejectsNonXhsHosts() {
        XhsImageProxyService proxy = new XhsImageProxyService(mock(XhsService.class));

        assertThat(proxy.loadImageByUrl("https://evil.example.com/a.jpg")).isEmpty();
        assertThat(proxy.loadImageByUrl("file:///etc/passwd")).isEmpty();
        assertThat(proxy.loadImageByUrl("")).isEmpty();
    }

    @Test
    void getNoteComments_keepsTopFiveByLikes() {
        server.enqueue(new MockResponse().setBody("""
                {"success":true,"items":[
                  {"id":"c1","content":"视角好棒","author":"番茄","likes":"12"},
                  {"id":"c2","content":"停车怎么收费","author":"悟空","likes":"88"},
                  {"id":"c3","content":"淡季去更多惊喜","author":"Lilac","likes":"3"},
                  {"id":"c4","content":"钟书阁太美","author":"小林","likes":"45"},
                  {"id":"c5","content":"收藏了","author":"阿May","likes":"0"},
                  {"id":"c6","content":"周末就去","author":"老王","likes":"9"}
                ]}
                """));

        List<Map<String, Object>> comments = service.getNoteComments("n1", "tok-1");

        assertThat(comments).hasSize(5);
        assertThat(comments.get(0).get("content")).isEqualTo("停车怎么收费");
        assertThat(comments.get(1).get("content")).isEqualTo("钟书阁太美");
        assertThat(comments.get(4).get("content")).isEqualTo("淡季去更多惊喜");
    }

    @Test
    void getNoteComments_unavailable_returnsEmpty() {
        server.enqueue(new MockResponse().setBody("{\"success\":false,\"code\":300011,\"msg\":\"登录已过期\"}"));

        assertThat(service.getNoteComments("n2", "")).isEmpty();
    }

    @Test
    void searchAttractionNotes_http461_reportsRateLimitInsteadOfEmptyList() {
        server.enqueue(new MockResponse()
                .setResponseCode(461)
                .setBody("{\"success\":true,\"data\":{\"items\":[]}}"));

        assertThatThrownBy(() -> service.searchAttractionNotes("国贸大厦", "深圳"))
                .isInstanceOf(XhsService.XhsFetchError.class)
                .hasMessageContaining("461");
    }

    @Test
    void searchAttractionNotes_secondServiceInstance_usesSnapshotWithoutRequestingXhs() throws Exception {
        server.enqueue(new MockResponse().setBody("""
                {"success":true,"data":{"items":[
                  {"id":"n9","xsec_token":"tok-9","note_card":{
                    "display_title":"杭州西湖漫步",
                    "desc":"断桥残雪",
                    "cover":{"url_default":"https://sns-webpic-qc.xhscdn.com/xihu.jpg"},
                    "user":{"nickname":"旅行小林"},
                    "interact_info":{"liked_count":"66"}}}
                ]}}
                """));
        assertThat(service.searchAttractionNotes("西湖", "杭州")).hasSize(1);
        int requestsAfterFirst = server.getRequestCount();

        // 新实例 = 进程重启后的场景：内存缓存没了，应该只读磁盘快照，不再请求小红书
        XhsService restarted = new XhsService(settings, new ObjectMapper(),
                mock(LlmService.class), mock(MapDispatcher.class));
        restarted.resetGuideSearchCooldown();
        List<Map<String, Object>> notes = restarted.searchAttractionNotes("西湖", "杭州");

        assertThat(notes).hasSize(1);
        assertThat(notes.get(0).get("title")).isEqualTo("杭州西湖漫步");
        assertThat(server.getRequestCount()).isEqualTo(requestsAfterFirst);
    }

    @Test
    void searchAttractionNotes_refreshTrue_bypassesSnapshot() throws Exception {
        server.enqueue(new MockResponse().setBody("""
                {"success":true,"data":{"items":[
                  {"id":"n10","xsec_token":"tok-10","note_card":{
                    "display_title":"初版笔记",
                    "cover":{"url_default":"https://sns-webpic-qc.xhscdn.com/a.jpg"}}}
                ]}}
                """));
        server.enqueue(new MockResponse().setBody("""
                {"success":true,"data":{"items":[
                  {"id":"n11","xsec_token":"tok-11","note_card":{
                    "display_title":"刷新后的笔记",
                    "cover":{"url_default":"https://sns-webpic-qc.xhscdn.com/b.jpg"}}}
                ]}}
                """));
        service.searchAttractionNotes("西湖", "杭州");

        List<Map<String, Object>> refreshed = service.searchAttractionNotes("西湖", "杭州", true);

        assertThat(refreshed).hasSize(1);
        assertThat(refreshed.get(0).get("title")).isEqualTo("刷新后的笔记");
        assertThat(server.getRequestCount()).isEqualTo(2);
    }
}
