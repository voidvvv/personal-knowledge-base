package com.zhaokx.personalkb.webingest.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.webingest.domain.ExtractedWebPage;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * 8.2 正文抽取：容器优先级、噪音剔除、块映射、标题兜底、空白折叠。
 */
class HtmlTextExtractorTest {

    private final HtmlTextExtractor extractor = new HtmlTextExtractor();

    private ExtractedWebPage extract(String html) {
        return extractor.extract(html.getBytes(StandardCharsets.UTF_8), "测试主机名");
    }

    @Test
    void articleContainer_winsOverBody_andNoiseRemoved() {
        String html = """
                <html><head><title>文章页</title>
                <style>.a{color:red}</style></head>
                <body>
                  <nav>首页 联系我们</nav>
                  <article>
                    <h1>主标题</h1>
                    <p>第一段正文内容，足以构成可检索的文本。</p>
                    <p>第二段正文。</p>
                  </article>
                  <footer>版权所有 链接声明</footer>
                </body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.parsed().title()).isEqualTo("文章页");
        String fullText = page.fullText();
        assertThat(fullText).contains("第一段正文内容");
        assertThat(fullText).doesNotContain("首页 联系我们");
        assertThat(fullText).doesNotContain("版权所有");
        assertThat(fullText).doesNotContain(".a{color:red}");
        assertThat(fullText).doesNotContain("文章页"); // head 里的 title 不进正文
    }

    @Test
    void mainContainer_usedWhenNoArticle() {
        String html = """
                <html><body>
                  <main><p>主区内容，比导航更值得进知识库。</p></main>
                  <p>主体上的游离段落。</p>
                </body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.fullText()).contains("主区内容");
        assertThat(page.fullText()).doesNotContain("游离段落");
    }

    @Test
    void bodyOnlyPage_collectsAllParagraphs_exceptNoise() {
        String html = """
                <html><body>
                  <script>var x = 1;</script>
                  <form><input></form>
                  <p>只有 body 的页面第一段。</p>
                  <p>只有 body 的页面第二段。</p>
                </body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.fullText()).contains("只有 body 的页面第一段");
        assertThat(page.fullText()).contains("只有 body 的页面第二段");
        assertThat(page.fullText()).doesNotContain("var x");
    }

    @Test
    void headingsMapToHeadingBlocks_andSplitterCanBuildPaths() {
        String html = """
                <html><body><article>
                  <h1>指南</h1><p>介绍。</p>
                  <h2>安装</h2><p>安装说明。</p>
                  <h3>依赖</h3><p>依赖说明。</p>
                </article></body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.parsed().blocks()).extracting(ParsedBlock::type)
                .containsExactly(BlockType.HEADING, BlockType.PARAGRAPH,
                        BlockType.HEADING, BlockType.PARAGRAPH,
                        BlockType.HEADING, BlockType.PARAGRAPH);
        assertThat(page.parsed().blocks().get(2).headingLevel()).isEqualTo(2);
    }

    @Test
    void tablesAndPreAndNestedList_notDuplicated() {
        String html = """
                <html><body>
                  <table><tr><th>项目</th><th>内容</th></tr><tr><td>年假</td><td>10 天</td></tr></table>
                  <pre>echo hello</pre>
                  <ul><li>列表项一 <p>段内文字</p></li><li>列表项二</li></ul>
                </body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.fullText()).contains("项目 | 内容");
        assertThat(page.fullText()).contains("年假 | 10 天");
        assertThat(page.fullText()).contains("echo hello");
        // li 与内嵌 p 各算一块，但 li 的整句保留，p 单独成块不重复 li 全文
        assertThat(page.fullText()).contains("列表项一");
        assertThat(page.parsed().blocks()).extracting(ParsedBlock::type)
                .contains(BlockType.TABLE_ROW, BlockType.CODE_BLOCK);
    }

    @Test
    void whitespaceCollapsed_andTitleFallbacks() {
        String html = """
                <html><body>
                  <p>多    空格
                   与换行   折叠</p>
                </body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.fullText()).contains("多 空格 与换行 折叠");
        // 标题三级兜底：无 title 无 h1 → 主机名
        assertThat(page.parsed().title()).isEqualTo("测试主机名");
    }

    @Test
    void titleFromH1_whenTitleTagMissing() {
        String html = """
                <html><body><h1>用 H1 当标题</h1><p>正文内容。</p></body></html>
                """;
        ExtractedWebPage page = extract(html);
        assertThat(page.parsed().title()).isEqualTo("用 H1 当标题");
    }

    @Test
    void titleTruncatedTo255() {
        String longTitle = "长".repeat(300);
        String html = "<html><head><title>" + longTitle + "</title></head><body><p>正文。</p></body></html>";
        ExtractedWebPage page = extract(html);
        assertThat(page.parsed().title()).hasSize(HtmlTextExtractor.MAX_TITLE_CHARS);
    }

    @Test
    void bodyTextTruncatedTo500k() {
        String para = "这是一段足够长的正文内容，用于撑起字数。".repeat(10);
        StringBuilder sb = new StringBuilder("<html><body>");
        while (sb.length() < 600_000) {
            sb.append("<p>").append(para).append("</p>");
        }
        sb.append("</body></html>");
        ExtractedWebPage page = extract(sb.toString());
        assertThat(page.fullText().length()).isLessThanOrEqualTo(HtmlTextExtractor.MAX_BODY_CHARS);
    }

    @Test
    void emptyPage_noBlocks() {
        ExtractedWebPage page = extract("<html><body></body></html>");
        assertThat(page.parsed().blocks()).isEmpty();
        assertThat(page.fullText()).isEmpty();
    }
}
