package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class NativeMediaParser implements BlockParser {

    private final ExternalMediaExtractor mediaExtractor;
    private int totalMediaProcessed = 0;

    public NativeMediaParser(ExternalMediaExtractor mediaExtractor) {
        this.mediaExtractor = mediaExtractor;
    }

    @Override
    public boolean supports(Element element) {
        String tagName = element.tagName().toLowerCase();
        return tagName.equals("figure") || 
               element.hasClass("thumb") || 
               tagName.equals("img") || 
               element.hasClass("gallerybox") || 
               tagName.equals("video") || 
               tagName.equals("audio");
    }

    @Override
    public void parse(Element element, ParseContext context) {
        String tagName = element.tagName().toLowerCase();
        
        Elements mediaNodes;
        if (tagName.equals("video") || tagName.equals("audio") || tagName.equals("img")) {
            mediaNodes = new Elements(element);
        } else {
            mediaNodes = element.select("img, video, audio");
        }
        
        Element captionEl = (tagName.equals("img") || tagName.equals("video") || tagName.equals("audio")) ? null : element.selectFirst("figcaption, .thumbcaption, .gallerytext");
        String galleryCaption = captionEl != null ? captionEl.text() : null;
        
        Set<String> allowedUrls = context.getAllowedMediaUrls();

        for (Element media : mediaNodes) {
            String mediaTag = media.tagName().toLowerCase();
            ChunkType mediaChunkType = mediaTag.equals("video") ? ChunkType.VIDEO : mediaTag.equals("audio") ? ChunkType.AUDIO : element.hasClass("gallerybox") ? ChunkType.GALLERY : ChunkType.IMAGE;
            String mediaTypeStr = mediaChunkType.name();
            
            String src = media.attr("src");
            if (src == null || src.isBlank()) {
                Element sourceEl = media.selectFirst("source");
                if (sourceEl != null) src = sourceEl.attr("src");
            }
            
            String originalUrl = getOriginalUrl(src);
            if (originalUrl.isBlank() || (allowedUrls != null && !allowedUrls.contains(originalUrl))) continue;
            
            totalMediaProcessed++;
            
            String alt = media.attr("alt");
            String safeAltText = alt != null ? alt : "";
            String safeGalleryCaption = galleryCaption != null ? galleryCaption : "";
            String caption = (safeAltText + "\n" + safeGalleryCaption).trim();
            if (caption.isBlank() && (mediaChunkType == ChunkType.VIDEO || mediaChunkType == ChunkType.AUDIO)) {
                caption = "Wikipedia " + mediaTypeStr;
            }

            Map<String, Object> mediaMetadata = new HashMap<>(context.getBaseMetadata());
            mediaMetadata.put("origin", "WIKIPEDIA");
            mediaMetadata.put("provider", "Wikimedia Commons");
            mediaMetadata.put("mediaUrl", originalUrl);
            mediaMetadata.put("type", mediaTypeStr);
            if (mediaChunkType == ChunkType.IMAGE || mediaChunkType == ChunkType.GALLERY) {
                mediaMetadata.put("thumbnailUrl", src);
            } else if (media.hasAttr("poster")) {
                mediaMetadata.put("thumbnailUrl", getOriginalUrl(media.attr("poster")));
            }
            mediaMetadata.put("caption", caption);
            
            String finalIndexedText = String.format("Media Type:\n%s\n\nSection:\n%s\n\nCaption:\n%s\n\nProvider:\nWikimedia Commons\n\nSource:\nWikipedia",
                    mediaTypeStr,
                    context.buildSectionPath(),
                    caption);

            String semanticId = context.getPageTitle().replace(" ", "_") + ":media" + context.getNextMediaCount();

            context.addChunk(SemanticChunk.builder()
                    .semanticId(semanticId)
                    .sourceType(SourceType.WIKIPEDIA)
                    .type(mediaChunkType)
                    .text(finalIndexedText.trim())
                    .sectionPath(context.buildSectionPath())
                    .order(context.getAndIncrementChunkOrder())
                    .metadata(mediaMetadata)
                    .build());
        }
        
        mediaExtractor.extract(element, context);
    }
    
    public int getTotalMediaProcessed() {
        return totalMediaProcessed;
    }

    private String getOriginalUrl(String src) {
        if (src == null || src.isBlank()) return "";
        if (src.startsWith("//")) src = "https:" + src;
        
        String originalUrl = src;
        if (src.contains("/thumb/")) {
            int thumbIndex = src.indexOf("/thumb/");
            String basePath = src.substring(0, thumbIndex) + "/";
            String rest = src.substring(thumbIndex + 7); // after "/thumb/"
            int lastSlashIndex = rest.lastIndexOf("/");
            if (lastSlashIndex != -1) {
                String originalPath = rest.substring(0, lastSlashIndex);
                originalUrl = basePath + originalPath;
            }
        }
        return originalUrl;
    }
}
