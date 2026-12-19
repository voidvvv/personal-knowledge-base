package com.zhaokx.personalkb.wiki;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zhaokx.personalkb.common.api.ApiException;
import com.zhaokx.personalkb.common.config.DeepSeekProperties;
import com.zhaokx.personalkb.llm.ChatGateway;
import com.zhaokx.personalkb.llm.ChatUsage;
import com.zhaokx.personalkb.wiki.WikiTypes.CompilerPage;
import com.zhaokx.personalkb.wiki.WikiTypes.PageType;
import com.zhaokx.personalkb.wiki.WikiTypes.Source;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class WikiCompilerTest {

    @Test
    void structuredCompilerReadsPriorKnowledgeAndTracksUsage() {
        UUID chunk = UUID.randomUUID();
        var oldPage = new CompilerPage("api", PageType.GUIDE, "接入", List.of(), "现用端口为 8080", List.of("需要核对新资料"));
        ChatGateway gateway = (request, listener) -> {
            assertThat(request.turns().getLast().content()).contains("现用端口为 8080", "需要核对新资料", "新端口为 9080");
            assertThat(request.maxOutputTokens()).isEqualTo(8192);
            listener.onDelta(output(chunk.toString()));
            listener.onComplete(new ChatUsage(12, 18, "stop"));
        };
        WikiCompiler compiler = compiler(gateway);
        try {
            var result = compiler.compile(List.of(source(chunk)), List.of(oldPage), null, () -> true);
            assertThat(result.model()).isEqualTo("fixture-model");
            assertThat(result.promptTokens()).isEqualTo(12);
            assertThat(result.completionTokens()).isEqualTo(18);
            assertThat(result.pages()).singleElement().satisfies(page -> {
                assertThat(page.conflicts()).containsExactly("资料端口有分歧");
                assertThat(page.blocks().getFirst().citations().getFirst().chunkId()).isEqualTo(chunk);
            });
        } finally {
            compiler.stop();
        }
    }

    @Test
    void structuredCompilerRejectsUnknownEvidence() {
        WikiCompiler compiler = compiler((request, listener) -> listener.onDelta(output(UUID.randomUUID().toString())));
        try {
            assertThatThrownBy(() -> compiler.compile(List.of(source(UUID.randomUUID())), List.of(), null, () -> true))
                    .isInstanceOf(ApiException.class);
        } finally {
            compiler.stop();
        }
    }

    @Test
    void structuredCompilerReportsTruncatedOutputAsProtocolConflict() {
        ChatGateway gateway = (request, listener) -> {
            // Even parseable output must not be accepted after a length stop.
            listener.onDelta("{\"pages\":[]}");
            listener.onComplete(new ChatUsage(12, 8192, "length"));
        };
        WikiCompiler compiler = compiler(gateway);
        try {
            assertThatThrownBy(() -> compiler.compile(List.of(source(UUID.randomUUID())), List.of(), null, () -> true))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("长度上限");
        } finally {
            compiler.stop();
        }
    }

    @Test
    void structuredCompilerReportsIncompleteJsonWithoutAssumingTokenLimit() {
        ChatGateway gateway = (request, listener) -> {
            listener.onDelta("{\"pages\":[");
            listener.onComplete(new ChatUsage(12, 18, "stop"));
        };
        WikiCompiler compiler = compiler(gateway);
        try {
            assertThatThrownBy(() -> compiler.compile(List.of(source(UUID.randomUUID())), List.of(), null, () -> true))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("JSON 不完整");
        } finally {
            compiler.stop();
        }
    }

    @Test
    void structuredCompilerReportsMalformedJsonWithoutIncludingResponse() {
        WikiCompiler compiler = compiler((request, listener) -> {
            listener.onDelta("{\"pages\":synthetic_marker}");
            listener.onComplete(new ChatUsage(12, 18, "stop"));
        });
        try {
            assertThatThrownBy(() -> compiler.compile(List.of(source(UUID.randomUUID())), List.of(), null, () -> true))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("未能解析为 JSON")
                    .hasMessageNotContaining("synthetic_marker");
        } finally {
            compiler.stop();
        }
    }

    private static WikiCompiler compiler(ChatGateway gateway) {
        var properties = new DeepSeekProperties("https://example.invalid", "", "fixture-model", 1, 500, 0.0);
        return new WikiCompiler(gateway, properties, new MockEnvironment());
    }

    private static Source source(UUID chunk) {
        return new Source(chunk, UUID.randomUUID(), 2, 0, "接入", "更新公告", "新端口为 9080");
    }

    private static String output(String chunk) {
        return """
                {"pages":[{"slug":"api","title":"接入","pageType":"GUIDE","aliases":[],
                  "blocks":[{"markdown":"新资料给出 9080。","citations":[{"chunkId":"%s","quote":"新端口为 9080"}]}],
                  "conflicts":["资料端口有分歧"]}]}
                """.formatted(chunk);
    }
}
