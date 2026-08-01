package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import java.util.HashMap;
import java.util.Map;

public class TableParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;

    public TableParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        return element.tagName().equalsIgnoreCase("table") && 
               (element.hasClass("infobox") || element.hasClass("wikitable"));
    }

    @Override
    public void parse(Element element, ParseContext context) {
        boolean isInfobox = element.hasClass("infobox");
        String tableData = isInfobox ? parseInfobox(element) : parseWikiTable(element);
        
        if (!tableData.isBlank()) {
            ChunkType type = isInfobox ? ChunkType.INFOBOX : ChunkType.WIKITABLE;
            String semanticId = context.getPageTitle().replace(" ", "_") + 
                    (isInfobox ? ":info" + context.getNextInfoCount() : ":table" + context.getNextTableCount());

            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());

            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(type)
                    .text(tableData)
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
        }
        mediaExtractor.extract(element, context);
    }

    private String parseWikiTable(Element table) {
        StringBuilder md = new StringBuilder();
        Elements rows = table.select("tr");
        boolean headerProcessed = false;
        for (Element row : rows) {
            Elements cells = row.select("th, td");
            if (cells.isEmpty()) continue;
            
            md.append("|");
            for (Element cell : cells) {
                md.append(" ").append(cell.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").replace("|", "\\|")).append(" |");
            }
            md.append("\n");
            
            if (!headerProcessed) {
                md.append("|");
                for (int i = 0; i < cells.size(); i++) {
                    md.append("---|");
                }
                md.append("\n");
                headerProcessed = true;
            }
        }
        return md.toString();
    }

    private String parseInfobox(Element table) {
        StringBuilder md = new StringBuilder();
        Elements rows = table.select("tr");
        for (Element row : rows) {
            Element th = row.selectFirst("th");
            Element td = row.selectFirst("td");
            if (th != null && td != null) {
                String key = th.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim();
                String value = td.text().replaceAll("\\[(?i)([a-z]|\\d+|note \\d+|citation needed)\\]", "").trim();
                if (!key.isEmpty() && !value.isEmpty()) {
                    md.append("**").append(key).append("**: ").append(value).append("\n");
                }
            }
        }
        return md.toString();
    }
}
