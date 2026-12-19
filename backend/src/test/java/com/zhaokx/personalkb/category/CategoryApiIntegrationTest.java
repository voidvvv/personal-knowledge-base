package com.zhaokx.personalkb.category;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zhaokx.personalkb.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 7.4 全部端点的成功路径与每种错误码（13.3 验收第 1 条），含 P1 预置数据断言。
 * 测试间共享容器数据库：每个用例用唯一名称，互不干扰。
 */
class CategoryApiIntegrationTest extends AbstractIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "/api/v1/categories";
    /** V2__seed_default_category.sql 固定的预置 UUID。 */
    private static final String SEED_ID = "7e9a4c1e-8b2d-4f3a-9c5e-1d2f3a4b5c6d";
    private static final String SEED_NAME = "默认知识库";

    private final AtomicInteger ipCounter = new AtomicInteger(20);

    @Autowired
    private JdbcClient jdbcClient;

    private RequestPostProcessor nextIp() {
        String ip = "10.6." + ipCounter.getAndIncrement() + ".7";
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }

    private JsonNode perform(MockHttpServletRequestBuilder builder, int expectedStatus) throws Exception {
        var result = mockMvc.perform(builder.with(nextIp()))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequestBuilder jsonBody(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8));
    }

    private static String createBody(String name, String description) {
        return createBody(name, description, null);
    }

    private static String createBody(String name, String description, Integer version) {
        var node = JSON.createObjectNode();
        node.put("name", name);
        if (description != null) {
            node.put("description", description);
        }
        if (version != null) {
            node.put("version", version);
        }
        return node.toString();
    }

    private JsonNode createCategory(String name, String description) throws Exception {
        return perform(jsonBody(post(BASE), createBody(name, description)), 201);
    }

    private String uniqueName(String prefix) {
        return prefix + UUID.randomUUID().toString().substring(0, 8);
    }

    /** P1（13.3 验收 4）：V2 预置的"默认知识库"存在，固定 UUID、version 0。 */
    @Test
    void seed_defaultCategoryExistsAfterMigration() throws Exception {
        var body = perform(get(BASE).param("keyword", SEED_NAME), 200);
        assertThat(body.get("data").get("total").asLong()).isEqualTo(1);
        var item = body.get("data").get("items").get(0);
        assertThat(item.get("id").asText()).isEqualTo(SEED_ID);
        assertThat(item.get("name").asText()).isEqualTo(SEED_NAME);
        assertThat(item.get("description").isNull()).isTrue();
        assertThat(item.get("version").asInt()).isEqualTo(0);
        assertThat(item.get("documentCount").asLong()).isEqualTo(0);
    }

    @Test
    void create_success_returns201WithBody() throws Exception {
        var name = uniqueName("cat-");
        var body = createCategory(name, "集成测试描述");
        assertThat(body.get("success").asBoolean()).isTrue();
        var data = body.get("data");
        assertThat(data.get("id").asText()).isNotBlank();
        assertThat(data.get("name").asText()).isEqualTo(name);
        assertThat(data.get("description").asText()).isEqualTo("集成测试描述");
        assertThat(data.get("version").asInt()).isEqualTo(0);
        assertThat(data.get("documentCount").asLong()).isEqualTo(0);
        assertThat(data.get("readyDocumentCount").asLong()).isEqualTo(0);
        assertThat(data.get("chunkCount").asLong()).isEqualTo(0);
        assertThat(data.get("createdAt").asText()).matches("\\d{4}-\\d{2}-\\d{2}T.*");
        assertThat(data.get("updatedAt").asText()).matches("\\d{4}-\\d{2}-\\d{2}T.*");
    }

    /** 16.10：名称去首尾空白；描述按传入原样存储（不再归一化为 null）。 */
    @Test
    void create_success_trimsName_storesDescriptionAsPassed() throws Exception {
        var name = uniqueName("cat-");
        var body = createCategory("  " + name + "  ", "空白名验证");
        assertThat(body.get("data").get("name").asText()).isEqualTo(name);
        assertThat(body.get("data").get("description").asText()).isEqualTo("空白名验证");
        assertThat(body.get("data").get("descriptionPresent").asBoolean()).isTrue();
    }

    /** 16.10：创建时描述空白（null 或纯空白）校验失败，错误进 details（field=description）。 */
    @Test
    void create_blankDescription_returns400WithDescriptionField() throws Exception {
        var body = perform(jsonBody(post(BASE), createBody(uniqueName("bd-"), "   ")), 400);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fieldMessages(body, "description")).isNotEmpty();
        var nullBody = perform(jsonBody(post(BASE), createBody(uniqueName("bd2-"), null)), 400);
        assertThat(fieldMessages(nullBody, "description")).isNotEmpty();
    }

    /** 16.10：更新时描述同样必填。 */
    @Test
    void update_blankDescription_returns400WithDescriptionField() throws Exception {
        var created = createCategory(uniqueName("ubd-"), "原描述");
        var id = created.get("data").get("id").asText();
        var body = perform(jsonBody(put(BASE + "/" + id), createBody(created.get("data").get("name").asText(), "  ", 0)), 400);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(fieldMessages(body, "description")).isNotEmpty();
    }

    @Test
    void create_duplicateName_returns409CategoryNameDuplicate() throws Exception {
        var name = uniqueName("dup-");
        createCategory(name, "重名铺垫");
        var body = perform(jsonBody(post(BASE), createBody(name, "重名验证")), 409);
        assertThat(body.get("code").asText()).isEqualTo("CATEGORY_NAME_DUPLICATE");
        assertThat(body.get("success").asBoolean()).isFalse();
    }

    @Test
    void create_blankName_returns400WithFieldDetails() throws Exception {
        var body = perform(jsonBody(post(BASE), createBody("   ", "描述")), 400);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.get("details").size()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void create_nameTooLong_returns400WithDetails() throws Exception {
        var body = perform(jsonBody(post(BASE), createBody("名".repeat(51), "长名验证")), 400);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.get("details").size()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void create_descriptionTooLong_returns400WithDetails() throws Exception {
        var body = perform(jsonBody(post(BASE), createBody(uniqueName("d-"), "描".repeat(201))), 400);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(body.get("details").size()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void create_multipleProblems_listsAllFields() throws Exception {
        var body = perform(jsonBody(post(BASE), createBody("   ", "描".repeat(201))), 400);
        assertThat(body.get("details").size()).isEqualTo(2);
        var firstField = body.get("details").get(0).get("field").asText();
        var secondField = body.get("details").get(1).get("field").asText();
        assertThat(List.of(firstField, secondField)).containsExactlyInAnyOrder("name", "description");
    }

    @Test
    void list_returnsPageShapeAndItems() throws Exception {
        var name1 = uniqueName("lst-");
        var name2 = uniqueName("lst-");
        createCategory(name1, "列表验证一");
        createCategory(name2, "列表验证二");
        var body = perform(get(BASE).param("page", "1").param("limit", "10"), 200);
        var data = body.get("data");
        assertThat(data.get("page").asInt()).isEqualTo(1);
        assertThat(data.get("limit").asInt()).isEqualTo(10);
        assertThat(data.get("total").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(data.get("items").size()).isLessThanOrEqualTo(10);
    }

    @Test
    void list_keyword_escapesLikeWildcards() throws Exception {
        var wildcardName = "a%b_c" + uniqueName("");
        createCategory(wildcardName, "通配符转义验证");
        var body = perform(get(BASE).param("keyword", "a%"), 200);
        var data = body.get("data");
        assertThat(data.get("total").asLong()).isEqualTo(1);
        assertThat(data.get("items").get(0).get("name").asText()).isEqualTo(wildcardName);
        var underscoreOnly = perform(get(BASE).param("keyword", "_"), 200);
        assertThat(underscoreOnly.get("data").get("total").asLong()).isEqualTo(1);
    }

    @Test
    void list_pageOutOfRange_returns400WithDetails() throws Exception {
        var pageZero = perform(get(BASE).param("page", "0"), 400);
        assertThat(fieldMessages(pageZero, "page")).isNotEmpty();
        var limitZero = perform(get(BASE).param("limit", "0"), 400);
        assertThat(fieldMessages(limitZero, "limit")).isNotEmpty();
        var limitOver = perform(get(BASE).param("limit", "101"), 400);
        assertThat(fieldMessages(limitOver, "limit")).isNotEmpty();
    }

    @Test
    void getById_success_returnsBody() throws Exception {
        var created = createCategory(uniqueName("get-"), "描述");
        var id = created.get("data").get("id").asText();
        var body = perform(get(BASE + "/" + id), 200);
        assertThat(body.get("data").get("id").asText()).isEqualTo(id);
        assertThat(body.get("data").get("version").asInt()).isEqualTo(0);
    }

    @Test
    void getById_notFound_returns404() throws Exception {
        var body = perform(get(BASE + "/" + UUID.randomUUID()), 404);
        assertThat(body.get("code").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    void getById_malformedId_returns400BadRequest() throws Exception {
        var body = perform(get(BASE + "/not-a-uuid"), 400);
        assertThat(body.get("code").asText()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void update_success_incrementsVersion() throws Exception {
        var created = createCategory(uniqueName("upd-"), "旧描述");
        var id = created.get("data").get("id").asText();
        var newName = uniqueName("upd2-");
        var body = perform(jsonBody(put(BASE + "/" + id), createBody(newName, "新描述", 0)), 200);
        assertThat(body.get("data").get("name").asText()).isEqualTo(newName);
        assertThat(body.get("data").get("version").asInt()).isEqualTo(1);
        assertThat(body.get("data").get("description").asText()).isEqualTo("新描述");
    }

    @Test
    void update_withoutVersion_lastWriteWins() throws Exception {
        var created = createCategory(uniqueName("upd-"), "无版本更新验证");
        var id = created.get("data").get("id").asText();
        var body = perform(jsonBody(put(BASE + "/" + id), createBody(uniqueName("upd3-"), "无版本更新新描述")), 200);
        assertThat(body.get("data").get("version").asInt()).isEqualTo(1);
    }

    @Test
    void update_versionConflict_returns409() throws Exception {
        var created = createCategory(uniqueName("vc-"), "版本冲突验证");
        var id = created.get("data").get("id").asText();
        var body = perform(jsonBody(put(BASE + "/" + id), createBody("改名", "版本冲突验证描述", 5)), 409);
        assertThat(body.get("code").asText()).isEqualTo("CATEGORY_VERSION_CONFLICT");
        assertThat(body.get("message").asText()).contains("请刷新后重试");
    }

    @Test
    void update_duplicateName_returns409() throws Exception {
        var first = createCategory(uniqueName("first-"), "改名冲突一");
        var second = createCategory(uniqueName("second-"), "改名冲突二");
        var firstId = first.get("data").get("id").asText();
        var firstName = first.get("data").get("name").asText();
        var secondId = second.get("data").get("id").asText();
        var body = perform(jsonBody(put(BASE + "/" + secondId), createBody(firstName, "改成已占用名")), 409);
        assertThat(body.get("code").asText()).isEqualTo("CATEGORY_NAME_DUPLICATE");
    }

    @Test
    void update_sameNameUnchanged_succeeds() throws Exception {
        var created = createCategory(uniqueName("same-"), "原描述");
        var id = created.get("data").get("id").asText();
        var name = created.get("data").get("name").asText();
        var body = perform(jsonBody(put(BASE + "/" + id), createBody(name, "改了描述")), 200);
        assertThat(body.get("data").get("version").asInt()).isEqualTo(1);
        assertThat(body.get("data").get("description").asText()).isEqualTo("改了描述");
    }

    @Test
    void update_notFound_returns404() throws Exception {
        var body = perform(jsonBody(put(BASE + "/" + UUID.randomUUID()), createBody("新名", "更新不存在的库")), 404);
        assertThat(body.get("code").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    void update_blankName_returns400WithDetails() throws Exception {
        var created = createCategory(uniqueName("uv-"), "空名更新验证");
        var id = created.get("data").get("id").asText();
        var body = perform(jsonBody(put(BASE + "/" + id), createBody("  ", "空名更新验证")), 400);
        assertThat(body.get("code").asText()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void delete_empty_directSuccess() throws Exception {
        var created = createCategory(uniqueName("del-"), "删除验证");
        var id = created.get("data").get("id").asText();
        perform(delete(BASE + "/" + id), 200);
        perform(get(BASE + "/" + id), 404);
    }

    @Test
    void delete_notFound_returns404() throws Exception {
        var body = perform(delete(BASE + "/" + UUID.randomUUID()), 404);
        assertThat(body.get("code").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    void delete_nonEmptyWithoutForce_returns409WithCounts() throws Exception {
        var created = createCategory(uniqueName("ne-"), "非空库验证");
        var id = UUID.fromString(created.get("data").get("id").asText());
        insertDocument(id, UUID.randomUUID(), "文档一");
        insertDocument(id, UUID.randomUUID(), "文档二");
        insertSession(id, UUID.randomUUID());
        var body = perform(delete(BASE + "/" + id + "?force=false"), 409);
        assertThat(body.get("code").asText()).isEqualTo("CATEGORY_NOT_EMPTY");
        assertThat(body.get("message").asText()).contains("2 个文档").contains("1 个会话");
        perform(get(BASE + "/" + id), 200);
    }

    /** v2（FR-A4/16.11）：force 删除后绑定行级联删除，会话本体保留。 */
    @Test
    void delete_nonEmptyWithForce_cascadesAllContent() throws Exception {
        var created = createCategory(uniqueName("fc-"), "强删级联验证");
        var id = UUID.fromString(created.get("data").get("id").asText());
        UUID sessionId = UUID.randomUUID();
        insertDocument(id, UUID.randomUUID(), "文档甲");
        insertSession(id, sessionId);
        perform(delete(BASE + "/" + id + "?force=true").param("confirmation", impactToken(BASE + "/" + id)), 200);
        perform(get(BASE + "/" + id), 404);
        assertThat(countRows("kb_document", id)).isEqualTo(0);
        assertThat(countBindings(id)).isZero();
        assertThat(sessionExists(sessionId)).isTrue();
    }

    private long countRows(String table, UUID categoryId) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM " + table + " WHERE category_id = :id")
                .param("id", categoryId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    private void insertDocument(UUID categoryId, UUID documentId, String title) {
        jdbcClient.sql("""
                INSERT INTO kb_document (id, category_id, source_type, title, status, source_url)
                VALUES (:id, :categoryId, 'WEB', :title, 'PENDING', :url)
                """)
                .param("id", documentId)
                .param("categoryId", categoryId)
                .param("title", title)
                .param("url", "https://example.com/" + documentId)
                .update();
    }

    private void insertSession(UUID categoryId, UUID sessionId) {
        jdbcClient.sql("INSERT INTO chat_session (id, title) VALUES (:id, 't')")
                .param("id", sessionId)
                .update();
        jdbcClient.sql("""
                INSERT INTO chat_session_category (session_id, category_id) VALUES (:sessionId, :categoryId)
                """)
                .param("sessionId", sessionId)
                .param("categoryId", categoryId)
                .update();
    }

    private long countBindings(UUID categoryId) {
        Long count = jdbcClient.sql("SELECT COUNT(*) FROM chat_session_category WHERE category_id = :id")
                .param("id", categoryId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    private boolean sessionExists(UUID sessionId) {
        Integer found = jdbcClient.sql("SELECT COUNT(*) FROM chat_session WHERE id = :id")
                .param("id", sessionId)
                .query(Integer.class)
                .single();
        return found != null && found > 0;
    }

    private static List<String> fieldMessages(JsonNode body, String field) {
        List<String> messages = new ArrayList<>();
        var details = body.get("details");
        if (details == null) {
            return messages;
        }
        for (var detail : details) {
            if (field.equals(detail.get("field").asText())) {
                messages.add(detail.get("message").asText());
            }
        }
        return messages;
    }
}
