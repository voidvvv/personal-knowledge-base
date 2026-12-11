package com.zhaokx.personalkb.llm.zhipu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.zhaokx.personalkb.common.api.ErrorCode;
import com.zhaokx.personalkb.common.config.MemoVisionProperties;
import com.zhaokx.personalkb.llm.LlmException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * 17.9.4 视觉调用形态：POST /chat/completions、模型名来自配置、图片传裸 base64、
 * 返回 content 原样取回；401 归为鉴权/配置错误（不再自动重试）。
 */
class ZhipuVisionAdapterTest {

    private static final MemoVisionProperties PROPERTIES = new MemoVisionProperties(
            true, "glm-4.1v-thinking-flash", 60, 300, 300_000L, false, 24, 86_400_000L, 600_000L);

    private record Fixture(ZhipuVisionAdapter adapter, MockRestServiceServer server) {
    }

    private static Fixture fixture() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://zhipu.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        return new Fixture(new ZhipuVisionAdapter(builder.build(), PROPERTIES,
                JsonMapper.builder().build()), server);
    }

    @Test
    void describeImage_sendsBareBase64AndParsesContent() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo("http://zhipu.test/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().string(containsString("\"model\":\"glm-4.1v-thinking-flash\"")))
                .andExpect(content().string(containsString("\"url\":\"AQID\"")))
                .andRespond(withSuccess(
                        "{\"choices\":[{\"message\":{\"content\":\"图里有白板。\\n文字：预算 600\"}}]}",
                        MediaType.APPLICATION_JSON));

        String text = fixture.adapter().describeImage(new byte[] {1, 2, 3}, "image/png");

        assertThat(text).isEqualTo("图里有白板。\n文字：预算 600");
        fixture.server().verify();
    }

    @Test
    void describeImage_unauthorized_isConfigError() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo("http://zhipu.test/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":\"1000\"}}"));

        assertThatThrownBy(() -> fixture.adapter().describeImage(new byte[] {1}, "image/png"))
                .isInstanceOf(LlmException.class)
                .satisfies(error -> assertThat(((LlmException) error).getErrorCode())
                        .isEqualTo(ErrorCode.LLM_CONFIG_ERROR));
    }

    @Test
    void describeImage_emptyContent_isUpstreamError() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo("http://zhipu.test/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"  \"}}]}",
                        MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> fixture.adapter().describeImage(new byte[] {1}, "image/png"))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("没有返回文字");
    }

    @Test
    void describe_doesNotLeakImageOrKey() {
        Fixture fixture = fixture();
        fixture.server().expect(requestTo("http://zhipu.test/chat/completions"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":\"down\"}"));
        try {
            fixture.adapter().describeImage(new byte[] {(byte) 0xAB, (byte) 0xCD}, "image/png");
        } catch (LlmException ex) {
            assertThat(ex.getMessage()).doesNotContain("q80=").doesNotContain("Bearer");
        }
    }
}
