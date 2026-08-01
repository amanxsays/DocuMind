package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import java.util.HashMap;
import java.util.Map;

public class MathParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;

    public MathParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        String tagName = element.tagName().toLowerCase();
        return tagName.equals("math") || element.hasClass("mwe-math-element");
    }

    @Override
    public void parse(Element element, ParseContext context) {
        String rawLatex = element.attr("alttext");
        if (rawLatex == null || rawLatex.isEmpty()) {
            Element img = element.selectFirst("img");
            if (img != null) rawLatex = img.attr("alt");
        }
        String readableText = element.text().trim();
        
        if (!((rawLatex == null || rawLatex.isBlank()) && readableText.isEmpty())) {
            StringBuilder mathText = new StringBuilder();
            if (rawLatex != null && !rawLatex.isBlank()) {
                mathText.append("Raw Latex:\n$$ ").append(rawLatex.trim()).append(" $$\n");
            }
            if (!readableText.isEmpty()) {
                mathText.append("Readable Text:\n").append(readableText);
            }
            
            String semanticId = context.getPageTitle().replace(" ", "_") + ":math" + context.getNextMathCount();
            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());
            
            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(ChunkType.MATH_FORMULA)
                    .text(mathText.toString().trim())
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
                    
            mediaExtractor.extract(element, context);
        }
    }
}
