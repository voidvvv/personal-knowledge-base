package com.zhaokx.personalkb.document.infrastructure.parser;

import com.zhaokx.personalkb.document.domain.BlockType;
import com.zhaokx.personalkb.document.domain.DocumentParser;
import com.zhaokx.personalkb.document.domain.ParsedBlock;
import com.zhaokx.personalkb.document.domain.ParsedDocument;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 3.4 txt 解析：按空行切段落，编码见 TextDecoders。
 */
public class PlainTextParser implements DocumentParser {

    @Override
    public ParsedDocument parse(InputStream content) throws IOException {
        String text = TextDecoders.decode(content.readAllBytes());
        List<ParsedBlock> blocks = new ArrayList<>();
        for (String paragraph : text.split("\\R\\s*\\R+")) {
            if (!paragraph.isBlank()) {
                blocks.add(new ParsedBlock(BlockType.PARAGRAPH, paragraph.strip(), 0));
            }
        }
        return new ParsedDocument("", blocks);
    }
}
