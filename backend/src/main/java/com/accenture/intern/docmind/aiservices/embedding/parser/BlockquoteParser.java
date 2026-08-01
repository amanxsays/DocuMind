package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import java.util.HashMap;
import java.util.Map;

public class BlockquoteParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;

    public BlockquoteParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        return element.tagName().equalsIgnoreCase("blockquote");
    }

    @Override
    public void parse(Element element, ParseContext context) {
        String text = element.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim();
        if (!text.isEmpty() && text.length() >= 10) {
            String semanticId = context.getPageTitle().replace(" ", "_") + ":bq" + context.getNextBqCount();
            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());
            
            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(ChunkType.BLOCKQUOTE)
                    .text(text)
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
        }
        mediaExtractor.extract(element, context);
    }
}
