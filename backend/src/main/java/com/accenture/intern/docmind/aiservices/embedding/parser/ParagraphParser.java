package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import java.util.HashMap;
import java.util.Map;

public class ParagraphParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;

    public ParagraphParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        String tagName = element.tagName().toLowerCase();
        return tagName.equals("p") || tagName.equals("ul") || tagName.equals("ol");
    }

    @Override
    public void parse(Element element, ParseContext context) {
        String tagName = element.tagName().toLowerCase();
        String text;
        
        if (tagName.equals("ul") || tagName.equals("ol")) {
            StringBuilder listText = new StringBuilder();
            for (Element li : element.select("li")) {
                listText.append("- ").append(li.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim()).append("\n");
            }
            text = listText.toString().trim();
        } else {
            text = element.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim();
        }
        
        if (!text.isEmpty() && text.length() >= 20) {
            ChunkType type = context.isHasSeenH2() ? ChunkType.PARAGRAPH : ChunkType.LEAD_SECTION;
            String suffix = tagName.equals("p") ? (":p" + context.getNextPCount()) : (":list" + context.getNextListCount());
            String semanticId = context.getPageTitle().replace(" ", "_") + (type == ChunkType.LEAD_SECTION ? ":summary_" : suffix);
            
            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());
            
            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(type)
                    .text(text)
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
        }
        mediaExtractor.extract(element, context);
    }
}
