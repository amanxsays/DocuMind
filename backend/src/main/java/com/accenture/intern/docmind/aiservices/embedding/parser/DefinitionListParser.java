package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import java.util.HashMap;
import java.util.Map;

public class DefinitionListParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;

    public DefinitionListParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        return element.tagName().equalsIgnoreCase("dl");
    }

    @Override
    public void parse(Element element, ParseContext context) {
        StringBuilder dlText = new StringBuilder();
        for (Element child : element.children()) {
            if (child.tagName().equals("dt")) {
                dlText.append("Term:\n").append(child.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim()).append("\n");
            } else if (child.tagName().equals("dd")) {
                dlText.append("Definition:\n").append(child.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim()).append("\n\n");
            }
        }
        String text = dlText.toString().trim();
        if (!text.isEmpty() && text.length() >= 10) {
            String semanticId = context.getPageTitle().replace(" ", "_") + ":dl" + context.getNextDlCount();
            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());
            
            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(ChunkType.DEFINITION_LIST)
                    .text(text)
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
        }
        mediaExtractor.extract(element, context);
    }
}
