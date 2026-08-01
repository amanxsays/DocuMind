package com.accenture.intern.docmind.aiservices.embedding.parser;

import com.accenture.intern.docmind.dto.context.SemanticChunk;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
public class WikipediaParser {

    private final List<BlockParser> parsers;
    private final NativeMediaParser nativeMediaParser;

    public WikipediaParser() {
        ExternalMediaExtractor extractor = new ExternalMediaExtractor();
        
        this.nativeMediaParser = new NativeMediaParser(extractor);
        
        parsers = new ArrayList<>();
        parsers.add(new ParagraphParser(extractor));
        parsers.add(new DefinitionListParser(extractor));
        parsers.add(new BlockquoteParser(extractor));
        parsers.add(new CodeBlockParser(extractor));
        parsers.add(new MathParser(extractor));
        parsers.add(new TableParser(extractor));
        parsers.add(this.nativeMediaParser);
    }

    public List<SemanticChunk> parse(Document doc, String pageTitle, List<String> categories) {
        ParseContext context = new ParseContext();
        context.setPageTitle(pageTitle);
        context.setCurrentH1(pageTitle);
        
        Map<String, Object> baseMetadata = new HashMap<>();
        context.setBaseMetadata(baseMetadata);
        
        Elements elements = doc.select("h1, h2, h3, h4, p, ul, ol, dl, blockquote, pre, math, span.mwe-math-element, table.infobox, table.wikitable, figure, div.thumb, li.gallerybox, table.infobox img, video, audio");
        
        Set<String> allowedMediaUrls = extractTopMediaUrls(elements);
        context.setAllowedMediaUrls(allowedMediaUrls);

        for (Element element : elements) {
            String tagName = element.tagName().toLowerCase();

            // Skip elements that are nested inside our other block-level elements to avoid duplication
            if (element.parents().stream().anyMatch(p -> p.is("table.infobox, table.wikitable, figure, div.thumb, dl, blockquote, li.gallerybox, video, audio"))) {
                // Allow explicit extraction of media inside infoboxes
                if (!((tagName.equals("img") || tagName.equals("video") || tagName.equals("audio")) && element.parents().stream().anyMatch(p -> p.hasClass("infobox")))) {
                    continue;
                }
            }

            if (tagName.equals("h1")) {
                context.setCurrentH1(element.text());
            } else if (tagName.equals("h2")) {
                context.setCurrentH2(element.text());
                context.setCurrentH3(null);
                context.setCurrentH4(null);
                context.setHasSeenH2(true);
            } else if (tagName.equals("h3")) {
                context.setCurrentH3(element.text());
                context.setCurrentH4(null);
            } else if (tagName.equals("h4")) {
                context.setCurrentH4(element.text());
            } else {
                for (BlockParser parser : parsers) {
                    if (parser.supports(element)) {
                        parser.parse(element, context);
                        break;
                    }
                }
            }
        }
        
        long videoCount = context.getChunks().stream().filter(c -> c.type() == com.accenture.intern.docmind.dto.context.ChunkType.VIDEO).count();
        long audioCount = context.getChunks().stream().filter(c -> c.type() == com.accenture.intern.docmind.dto.context.ChunkType.AUDIO).count();
        long imageCount = context.getChunks().stream().filter(c -> c.type() == com.accenture.intern.docmind.dto.context.ChunkType.IMAGE || c.type() == com.accenture.intern.docmind.dto.context.ChunkType.GALLERY).count();
        
        log.info("\n--- Wikipedia Media Summary ---\n" +
                 "Total native media allowed: {}\n" +
                 "Videos Extracted: {}\n" +
                 "Audio Extracted: {}\n" +
                 "Images Extracted: {}\n" +
                 "-------------------------------",
                 nativeMediaParser.getTotalMediaProcessed(), videoCount, audioCount, imageCount);
                 
        return context.getChunks();
    }

    private static class MediaCandidate {
        String url;
        double score;
        String sectionPath;
        String tagName;
        MediaCandidate(String url, double score, String sectionPath, String tagName) {
            this.url = url;
            this.score = score;
            this.sectionPath = sectionPath;
            this.tagName = tagName;
        }
    }

    private String buildSectionPath(String h2, String h3, String h4) {
        List<String> path = new ArrayList<>();
        if (h2 != null) path.add(h2);
        if (h3 != null) path.add(h3);
        if (h4 != null) path.add(h4);
        return path.isEmpty() ? "Lead" : String.join(" > ", path);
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

    private Set<String> extractTopMediaUrls(Elements elements) {
        String currentH2 = null, currentH3 = null, currentH4 = null;
        boolean hasSeenH2 = false;
        
        List<MediaCandidate> candidates = new ArrayList<>();
        int totalMedia = 0;
        
        for (Element element : elements) {
            String tagName = element.tagName().toLowerCase();
            
            if (tagName.equals("h2")) {
                currentH2 = element.text(); currentH3 = null; currentH4 = null;
                hasSeenH2 = true;
            } else if (tagName.equals("h3")) {
                currentH3 = element.text(); currentH4 = null;
            } else if (tagName.equals("h4")) {
                currentH4 = element.text();
            }
            
            if (element.parents().stream().anyMatch(p -> p.is("table.infobox, table.wikitable, figure, div.thumb, dl, blockquote, li.gallerybox, video, audio"))) {
                if (!((tagName.equals("img") || tagName.equals("video") || tagName.equals("audio")) && element.parents().stream().anyMatch(p -> p.hasClass("infobox")))) {
                    continue;
                }
            }

            if (tagName.equals("figure") || element.hasClass("thumb") || tagName.equals("img") || element.hasClass("gallerybox") || tagName.equals("video") || tagName.equals("audio")) {
                Elements mediaNodes;
                if (tagName.equals("video") || tagName.equals("audio") || tagName.equals("img")) {
                    mediaNodes = new Elements(element);
                } else {
                    mediaNodes = element.select("img, video, audio");
                }
                
                Element captionEl = (tagName.equals("img") || tagName.equals("video") || tagName.equals("audio")) ? null : element.selectFirst("figcaption, .thumbcaption, .gallerytext");
                String galleryCaption = captionEl != null ? captionEl.text() : null;
                boolean isInfobox = (tagName.equals("img") || tagName.equals("video") || tagName.equals("audio")) && element.parents().stream().anyMatch(p -> p.hasClass("infobox"));
                
                String sectionPath = buildSectionPath(currentH2, currentH3, currentH4);
                
                for (Element media : mediaNodes) {
                    String src = media.attr("src");
                    if (src == null || src.isBlank()) {
                        Element sourceEl = media.selectFirst("source");
                        if (sourceEl != null) src = sourceEl.attr("src");
                    }
                    String originalUrl = getOriginalUrl(src);
                    if (originalUrl.isBlank()) continue;
                    
                    totalMedia++;
                    
                    String alt = media.attr("alt");
                    
                    double score = 0;
                    if (isInfobox) score += 1000;
                    if (!hasSeenH2) score += 300; // Lead section
                    
                    boolean hasMeaningfulCaption = false;
                    if (galleryCaption != null && !galleryCaption.isBlank()) {
                        score += galleryCaption.length() * 0.2;
                        hasMeaningfulCaption = true;
                    }
                    if (alt != null && !alt.isBlank()) {
                        score += alt.length() * 0.2;
                        hasMeaningfulCaption = true;
                    }
                    if (hasMeaningfulCaption) score += 100;
                    if (media.tagName().equals("video") || media.tagName().equals("audio")) score += 500; // Give weight to video/audio
                    
                    String lowerUrl = originalUrl.toLowerCase();
                    if (lowerUrl.contains("icon") || lowerUrl.contains("logo") || lowerUrl.contains("20px-") || lowerUrl.contains("px-") || lowerUrl.endsWith(".svg")) {
                        score -= 500;
                    }
                    if (lowerUrl.contains("portal") || lowerUrl.contains("hatnote") || lowerUrl.contains("template")) {
                        score -= 500;
                    }
                    
                    candidates.add(new MediaCandidate(originalUrl, score, sectionPath, media.tagName().toLowerCase()));
                }
            }
        }
        
        candidates.sort((a, b) -> Double.compare(b.score, a.score));
        
        int targetMaxMedia = Math.min(12, Math.max(6, totalMedia / 3));
        
        Set<String> selectedUrls = new java.util.HashSet<>();
        Map<String, Integer> sectionCounts = new HashMap<>();
        
        int imageCount = 0;
        for (MediaCandidate c : candidates) {
            if (c.tagName.equals("video") || c.tagName.equals("audio")) {
                selectedUrls.add(c.url); // always keep intentional audio/video
                continue;
            }
            
            int count = sectionCounts.getOrDefault(c.sectionPath, 0);
            if (count < 2 || c.score >= 1000) { // allow infoboxes to bypass section limits
                if (imageCount < targetMaxMedia) {
                    selectedUrls.add(c.url);
                    sectionCounts.put(c.sectionPath, count + 1);
                    imageCount++;
                }
            }
        }
        
        return selectedUrls;
    }
}
