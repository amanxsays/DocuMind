package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import java.util.HashMap;
import java.util.Map;

public class CodeBlockParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;

    public CodeBlockParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        return element.tagName().equalsIgnoreCase("pre");
    }

    @Override
    public void parse(Element element, ParseContext context) {
        String text = element.text().trim();
        if (!text.isEmpty()) {
            String semanticId = context.getPageTitle().replace(" ", "_") + ":code" + context.getNextCodeCount();
            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());
            
            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(ChunkType.CODE_BLOCK)
                    .text(text)
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
                    
            mediaExtractor.extract(element, context);
        }
    }
}
