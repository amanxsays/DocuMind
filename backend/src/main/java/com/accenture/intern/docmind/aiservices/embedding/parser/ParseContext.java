package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.SemanticChunk;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Getter
@Setter
public class ParseContext {
    private String pageTitle;
    private String currentH1;
    private String currentH2;
    private String currentH3;
    private String currentH4;
    private boolean hasSeenH2;
    
    private int chunkOrder = 1;
    private int pCount = 1;
    private int listCount = 1;
    private int tableCount = 1;
    private int infoCount = 1;
    private int dlCount = 1;
    private int bqCount = 1;
    private int codeCount = 1;
    private int mathCount = 1;
    private int mediaCount = 1;
    
    private Map<String, Object> baseMetadata = new HashMap<>();
    private Set<String> allowedMediaUrls;
    private List<SemanticChunk> chunks = new ArrayList<>();

    public String buildSectionPath() {
        List<String> path = new ArrayList<>();
        if (currentH2 != null) path.add(currentH2);
        if (currentH3 != null) path.add(currentH3);
        if (currentH4 != null) path.add(currentH4);
        return path.isEmpty() ? "Lead" : String.join(" > ", path);
    }
    
    public int getAndIncrementChunkOrder() { return chunkOrder++; }
    public int getNextPCount() { return pCount++; }
    public int getNextListCount() { return listCount++; }
    public int getNextTableCount() { return tableCount++; }
    public int getNextInfoCount() { return infoCount++; }
    public int getNextDlCount() { return dlCount++; }
    public int getNextBqCount() { return bqCount++; }
    public int getNextCodeCount() { return codeCount++; }
    public int getNextMathCount() { return mathCount++; }
    public int getNextMediaCount() { return mediaCount++; }
    
    public void addChunk(SemanticChunk chunk) {
        this.chunks.add(chunk);
    }
}
