package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class ExternalMediaExtractor {

    public enum MediaType {
        VIDEO, AUDIO, WEBSITE
    }

    public static class ClassifiedResource {
        public final MediaType type;
        public final String provider;
        public final String thumbnailUrl;

        public ClassifiedResource(MediaType type, String provider, String thumbnailUrl) {
            this.type = type;
            this.provider = provider;
            this.thumbnailUrl = thumbnailUrl;
        }
    }

    public void extract(Element container, ParseContext context) {
        String sectionPath = context.buildSectionPath();
        String lowerPath = sectionPath.toLowerCase();
        boolean isExcluded = lowerPath.contains("references") || 
                             lowerPath.contains("notes") || 
                             lowerPath.contains("bibliography") || 
                             lowerPath.contains("further reading");
                             
        if (isExcluded) {
            return;
        }

        for (Element link : container.select("a[href]")) {
            String href = link.attr("href");
            if (href.startsWith("//")) href = "https:" + href;
            else if (href.startsWith("/")) href = "https://en.wikipedia.org" + href;
            
            ClassifiedResource resource = classifyUrl(href);
            if (resource.type == MediaType.WEBSITE) continue;
            
            String caption = link.text().trim();
            if (caption.isEmpty()) caption = "External " + resource.type.name().toLowerCase();
            
            Map<String, Object> meta = new HashMap<>(context.getBaseMetadata());
            meta.put("provider", resource.provider);
            meta.put("origin", "WIKIPEDIA");
            meta.put("mediaUrl", href);
            if (resource.thumbnailUrl != null) {
                meta.put("thumbnailUrl", resource.thumbnailUrl);
            }
            meta.put("caption", caption);
            
            String semanticText = String.format("Media Type:\n%s\n\nSection:\n%s\n\nCaption:\n%s\n\nProvider:\n%s\n\nSource:\nWikipedia",
                    resource.type.name(),
                    sectionPath,
                    caption,
                    resource.provider);
            
            ChunkType chunkType = resource.type == MediaType.VIDEO ? ChunkType.VIDEO : ChunkType.AUDIO;
            String semanticId = context.getPageTitle().replace(" ", "_") + ":ext_media_" + UUID.randomUUID().toString().substring(0, 8);
            
            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(chunkType)
                    .text(semanticText)
                    .sectionPath(sectionPath)
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(meta)
                    .build());
        }
    }

    private ClassifiedResource classifyUrl(String url) {
        if (url == null) return new ClassifiedResource(MediaType.WEBSITE, "Web", null);
        String lowerUrl = url.toLowerCase();
        
        if (lowerUrl.contains("youtube.com/watch") || lowerUrl.contains("youtu.be/")) {
            String id = extractYouTubeId(url);
            String thumb = id != null ? "https://img.youtube.com/vi/" + id + "/0.jpg" : null;
            return new ClassifiedResource(MediaType.VIDEO, "YouTube", thumb);
        }
        if (lowerUrl.contains("vimeo.com/")) {
            return new ClassifiedResource(MediaType.VIDEO, "Vimeo", null);
        }
        if (lowerUrl.contains("upload.wikimedia.org") || lowerUrl.contains("commons.wikimedia.org")) {
            if (lowerUrl.endsWith(".ogg") || lowerUrl.endsWith(".mp3") || lowerUrl.endsWith(".wav")) {
                return new ClassifiedResource(MediaType.AUDIO, "Wikimedia Commons", null);
            }
            if (lowerUrl.endsWith(".webm") || lowerUrl.endsWith(".mp4") || lowerUrl.endsWith(".ogv")) {
                return new ClassifiedResource(MediaType.VIDEO, "Wikimedia Commons", null);
            }
        }
        if (lowerUrl.endsWith(".mp4") || lowerUrl.endsWith(".webm") || lowerUrl.endsWith(".ogv")) return new ClassifiedResource(MediaType.VIDEO, "Direct Link", null);
        if (lowerUrl.endsWith(".mp3") || lowerUrl.endsWith(".ogg") || lowerUrl.endsWith(".wav")) return new ClassifiedResource(MediaType.AUDIO, "Direct Link", null);
        
        return new ClassifiedResource(MediaType.WEBSITE, "Web", null);
    }
    
    private String extractYouTubeId(String url) {
        if (url == null) return null;
        if (url.contains("youtube.com/watch?v=")) {
            int idx = url.indexOf("v=") + 2;
            int end = url.indexOf("&", idx);
            if (end == -1) end = url.length();
            return url.substring(idx, end);
        } else if (url.contains("youtu.be/")) {
            int idx = url.indexOf("youtu.be/") + 9;
            int end = url.indexOf("?", idx);
            if (end == -1) end = url.length();
            return url.substring(idx, end);
        }
        return null;
    }
}
