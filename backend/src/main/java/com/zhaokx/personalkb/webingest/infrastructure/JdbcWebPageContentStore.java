package com.zhaokx.personalkb.webingest.infrastructure;

import com.zhaokx.personalkb.document.domain.ParsedDocument;
import com.zhaokx.personalkb.document.domain.WebPageContentStore;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * kb_web_page_content 仓储实现：ParsedDocument 与 JSON 的互转（Jackson 3，
 * 只在 infrastructure 层用）。ON CONFLICT 幂等写入，内容更新时覆盖。
 */
@Repository
public class JdbcWebPageContentStore implements WebPageContentStore {

    private final JdbcClient jdbcClient;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public JdbcWebPageContentStore(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    public void save(UUID documentId, ParsedDocument parsed) {
        String json = mapper.writeValueAsString(WebPageJson.of(parsed));
        jdbcClient.sql("""
                INSERT INTO kb_web_page_content (document_id, blocks_json, fetched_at)
                VALUES (:documentId, :blocksJson, now())
                ON CONFLICT (document_id) DO UPDATE SET blocks_json = EXCLUDED.blocks_json, fetched_at = now()
                """)
                .param("documentId", documentId)
                .param("blocksJson", json)
                .update();
    }

    @Override
    public Optional<ParsedDocument> find(UUID documentId) {
        return jdbcClient.sql("SELECT blocks_json FROM kb_web_page_content WHERE document_id = :documentId")
                .param("documentId", documentId)
                .query((rs, rowNum) -> rs.getString("blocks_json"))
                .optional()
                .map(this::deserialize);
    }

    private ParsedDocument deserialize(String json) {
        WebPageJson wrapper = mapper.readValue(json, WebPageJson.class);
        return wrapper.toParsed();
    }

    /** JSON 形状（record，不可变）：标题 + 块列表。 */
    record WebPageJson(String title, List<BlockJson> blocks) {

        static WebPageJson of(ParsedDocument parsed) {
            List<BlockJson> blocks = parsed.blocks().stream()
                    .map(block -> new BlockJson(block.type().name(), block.text(), block.headingLevel()))
                    .toList();
            return new WebPageJson(parsed.title(), blocks);
        }

        ParsedDocument toParsed() {
            List<com.zhaokx.personalkb.document.domain.ParsedBlock> blocks = this.blocks().stream()
                    .map(block -> new com.zhaokx.personalkb.document.domain.ParsedBlock(
                            com.zhaokx.personalkb.document.domain.BlockType.valueOf(block.type()),
                            block.text(),
                            block.headingLevel()))
                    .toList();
            return new ParsedDocument(title, blocks);
        }
    }

    /** 单个块的 JSON 形状。 */
    record BlockJson(String type, String text, int headingLevel) {
    }
}
