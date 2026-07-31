package com.accenture.intern.docmind.aiservices.embedding;

import com.accenture.intern.docmind.dto.context.ChunkType;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.accenture.intern.docmind.dto.context.SourceType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.accenture.intern.docmind.aiservices.vision.ImageVisionService;
import com.accenture.intern.docmind.aiservices.vision.SemanticImage;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.security.MessageDigest;
import java.util.HexFormat;

@Slf4j
@Service
public class WikipediaIngestionService {

    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    private final ImageVisionService imageVisionService;
    private final StringRedisTemplate redisTemplate;

    private static final long MIN_DELAY_NANOS = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(600); // 1 request every 600ms
    private long nextAvailableTime = System.nanoTime();
    private final java.util.concurrent.atomic.AtomicLong pauseUntilTime = new java.util.concurrent.atomic.AtomicLong(0);

    public WikipediaIngestionService(WebClient.Builder webClientBuilder, ObjectMapper objectMapper, ImageVisionService imageVisionService, StringRedisTemplate redisTemplate) {
        this.webClient = webClientBuilder
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(100 * 1024 * 1024)) // increased to 100MB for high-res Wikipedia images
                .build();
        this.objectMapper = objectMapper;
        this.imageVisionService = imageVisionService;
        this.redisTemplate = redisTemplate;
    }

    private void acquireRateLimit() throws InterruptedException {
        // 1. Check global pause first
        long pauseTime = pauseUntilTime.get();
        if (pauseTime > 0) {
            long current = System.currentTimeMillis();
            if (current < pauseTime) {
                Thread.sleep(pauseTime - current);
            }
        }

        // 2. Base rate limiter (synchronize only the timestamp calculation)
        long targetTime;
        synchronized (this) {
            long now = System.nanoTime();
            if (nextAvailableTime <= now) {
                targetTime = now;
                nextAvailableTime = now + MIN_DELAY_NANOS;
            } else {
                targetTime = nextAvailableTime;
                nextAvailableTime = targetTime + MIN_DELAY_NANOS;
            }
        }

        // Sleep OUTSIDE the lock
        long delayNanos = targetTime - System.nanoTime();
        if (delayNanos > 0) {
            Thread.sleep(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(delayNanos));
        }
    }

    public List<SemanticChunk> fetchAndParse(String pageTitle) {
        String normalizedTitle = pageTitle.replace(" ", "_");
        
        List<String> categories = fetchCategories(normalizedTitle);
        String html = fetchHtml(normalizedTitle);

        if (html == null || html.isBlank()) {
            throw new RuntimeException("Could not fetch HTML for Wikipedia page: " + pageTitle);
        }

        return parseHtmlToSemanticChunks(html, pageTitle, categories);
    }

    private List<String> fetchCategories(String pageTitle) {
        try {
            String json = webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .scheme("https")
                            .host("en.wikipedia.org")
                            .path("/w/api.php")
                            .queryParam("action", "query")
                            .queryParam("format", "json")
                            .queryParam("prop", "categories")
                            .queryParam("cllimit", "50")
                            .queryParam("titles", pageTitle)
                            .build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();

            JsonNode root = objectMapper.readTree(json);
            JsonNode queryNode = root.path("query");
            if (!queryNode.isMissingNode()) {
                JsonNode pages = queryNode.path("pages");
                if (!pages.isMissingNode() && pages.elements().hasNext()) {
                    JsonNode pageNode = pages.elements().next();
                    JsonNode categoriesNode = pageNode.path("categories");
                    if (categoriesNode.isArray()) {
                        List<String> cats = new ArrayList<>();
                        for (JsonNode cat : categoriesNode) {
                            String title = cat.path("title").asText("");
                            if (title.startsWith("Category:")) {
                            title = title.substring(9);
                        }
                        cats.add(title);
                    }
                    return cats;
                }
                }
            }
        } catch (Exception e) {
            log.error("Failed to fetch categories for Wikipedia page '{}'", pageTitle, e);
        }
        return new ArrayList<>();
    }

    private String fetchHtml(String pageTitle) {
        try {
            return webClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .scheme("https")
                            .host("en.wikipedia.org")
                            .path("/api/rest_v1/page/html/" + pageTitle)
                            .build())
                    .retrieve()
                    .bodyToMono(String.class)
                    .block();
        } catch (Exception e) {
            log.error("Failed to fetch HTML for Wikipedia page '{}'", pageTitle, e);
            return null;
        }
    }

    private List<SemanticChunk> parseHtmlToSemanticChunks(String html, String pageTitle, List<String> categories) {
        List<SemanticChunk> chunks = new ArrayList<>();
        Document doc = Jsoup.parse(html);
        
        Elements elements = doc.select("h1, h2, h3, h4, p, ul, ol, dl, blockquote, pre, math, span.mwe-math-element, table.infobox, table.wikitable, figure, div.thumb, li.gallerybox, table.infobox img");
        
        String currentH1 = pageTitle;
        String currentH2 = null;
        String currentH3 = null;
        String currentH4 = null;
        
        boolean hasSeenH2 = false;
        int chunkOrder = 1;
        int pCount = 1;
        int listCount = 1;
        int imgCount = 1;
        int tableCount = 1;
        int infoCount = 1;
        int dlCount = 1;
        int bqCount = 1;
        int codeCount = 1;
        int mathCount = 1;

        Map<String, Object> baseMetadata = new HashMap<>();
        baseMetadata.put("categories", categories);

        java.util.Set<String> allowedImageUrls = extractTopImageUrls(elements);
        
        boolean skipImageDownloads = false;
        
        int totalImagesProcessed = 0;
        int imagesDownloaded = 0;
        int imagesSkippedRateLimit = 0;
        int captionOnlyChunks = 0;

        for (Element element : elements) {
            String tagName = element.tagName().toLowerCase();

            // Skip elements that are nested inside our other block-level elements to avoid duplication
            if (element.parents().stream().anyMatch(p -> p.is("table.infobox, table.wikitable, figure, div.thumb, dl, blockquote, li.gallerybox"))) {
                // Allow explicit extraction of images inside infoboxes (like movie posters)
                if (!(tagName.equals("img") && element.parents().stream().anyMatch(p -> p.hasClass("infobox")))) {
                    continue;
                }
            }
            
            if (tagName.equals("h1")) {
                currentH1 = element.text();
            } else if (tagName.equals("h2")) {
                currentH2 = element.text();
                currentH3 = null;
                currentH4 = null;
                hasSeenH2 = true;
            } else if (tagName.equals("h3")) {
                currentH3 = element.text();
                currentH4 = null;
            } else if (tagName.equals("h4")) {
                currentH4 = element.text();
            } else if (tagName.equals("p") || tagName.equals("ul") || tagName.equals("ol")) {
                String text;
                if (tagName.equals("ul") || tagName.equals("ol")) {
                    StringBuilder listText = new StringBuilder();
                    for (Element li : element.select("li")) {
                        listText.append("- ").append(li.text().replaceAll("\\[\\d+\\]", "").trim()).append("\n");
                    }
                    text = listText.toString().trim();
                } else {
                    text = element.text().replaceAll("\\[\\d+\\]", "").trim();
                }
                
                if (text.isEmpty() || text.length() < 20) continue; // Skip empty or tiny paragraphs/lists

                ChunkType type = hasSeenH2 ? ChunkType.PARAGRAPH : ChunkType.LEAD_SECTION;
                String suffix = tagName.equals("p") ? (":p" + pCount++) : (":list" + listCount++);
                String semanticId = pageTitle.replace(" ", "_") + (type == ChunkType.LEAD_SECTION ? ":summary_" : suffix);
                
                Map<String, Object> meta = new HashMap<>(baseMetadata);
                meta.put("htmlTag", tagName);

                chunks.add(SemanticChunk.builder()
                        .semanticId(semanticId)
                        .sourceType(SourceType.WIKIPEDIA)
                        .type(type)
                        .text(text)
                        .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                        .order(chunkOrder++)
                        .metadata(meta)
                        .build());

            } else if (tagName.equals("dl")) {
                StringBuilder dlText = new StringBuilder();
                for (Element child : element.children()) {
                    if (child.tagName().equals("dt")) {
                        dlText.append("Term:\n").append(child.text().trim()).append("\n");
                    } else if (child.tagName().equals("dd")) {
                        dlText.append("Definition:\n").append(child.text().trim()).append("\n\n");
                    }
                }
                String text = dlText.toString().trim();
                if (text.isEmpty() || text.length() < 10) continue;
                
                String semanticId = pageTitle.replace(" ", "_") + ":dl" + dlCount++;
                Map<String, Object> meta = new HashMap<>(baseMetadata);
                meta.put("htmlTag", tagName);
                
                chunks.add(SemanticChunk.builder()
                        .semanticId(semanticId)
                        .sourceType(SourceType.WIKIPEDIA)
                        .type(ChunkType.DEFINITION_LIST)
                        .text(text)
                        .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                        .order(chunkOrder++)
                        .metadata(meta)
                        .build());

            } else if (tagName.equals("blockquote")) {
                String text = element.text().trim();
                if (text.isEmpty() || text.length() < 10) continue;
                
                String semanticId = pageTitle.replace(" ", "_") + ":bq" + bqCount++;
                Map<String, Object> meta = new HashMap<>(baseMetadata);
                meta.put("htmlTag", tagName);
                
                chunks.add(SemanticChunk.builder()
                        .semanticId(semanticId)
                        .sourceType(SourceType.WIKIPEDIA)
                        .type(ChunkType.BLOCKQUOTE)
                        .text(text)
                        .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                        .order(chunkOrder++)
                        .metadata(meta)
                        .build());

            } else if (tagName.equals("pre")) {
                String text = element.text().trim();
                if (text.isEmpty()) continue;
                
                String semanticId = pageTitle.replace(" ", "_") + ":code" + codeCount++;
                Map<String, Object> meta = new HashMap<>(baseMetadata);
                meta.put("htmlTag", tagName);
                
                chunks.add(SemanticChunk.builder()
                        .semanticId(semanticId)
                        .sourceType(SourceType.WIKIPEDIA)
                        .type(ChunkType.CODE_BLOCK)
                        .text(text)
                        .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                        .order(chunkOrder++)
                        .metadata(meta)
                        .build());

            } else if (tagName.equals("math") || element.hasClass("mwe-math-element")) {
                String rawLatex = element.attr("alttext");
                if (rawLatex == null || rawLatex.isEmpty()) {
                    Element img = element.selectFirst("img");
                    if (img != null) rawLatex = img.attr("alt");
                }
                String readableText = element.text().trim();
                
                if ((rawLatex == null || rawLatex.isBlank()) && readableText.isEmpty()) continue;
                
                StringBuilder mathText = new StringBuilder();
                if (rawLatex != null && !rawLatex.isBlank()) {
                    mathText.append("Raw Latex:\n$$ ").append(rawLatex.trim()).append(" $$\n");
                }
                if (!readableText.isEmpty()) {
                    mathText.append("Readable Text:\n").append(readableText);
                }
                
                String semanticId = pageTitle.replace(" ", "_") + ":math" + mathCount++;
                Map<String, Object> meta = new HashMap<>(baseMetadata);
                meta.put("htmlTag", tagName);
                
                chunks.add(SemanticChunk.builder()
                        .semanticId(semanticId)
                        .sourceType(SourceType.WIKIPEDIA)
                        .type(ChunkType.MATH_FORMULA)
                        .text(mathText.toString().trim())
                        .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                        .order(chunkOrder++)
                        .metadata(meta)
                        .build());

            } else if (tagName.equals("table")) {
                boolean isInfobox = element.hasClass("infobox");
                boolean isWikitable = element.hasClass("wikitable");
                
                if (isInfobox || isWikitable) {
                    String tableData = isInfobox ? parseInfobox(element) : parseWikiTable(element);
                    if (tableData.isBlank()) continue;

                    ChunkType type = isInfobox ? ChunkType.INFOBOX : ChunkType.WIKITABLE;
                    String semanticId = pageTitle.replace(" ", "_") + (isInfobox ? ":info" + infoCount++ : ":table" + tableCount++);

                    Map<String, Object> meta = new HashMap<>(baseMetadata);
                    meta.put("htmlTag", tagName);

                    chunks.add(SemanticChunk.builder()
                            .semanticId(semanticId)
                            .sourceType(SourceType.WIKIPEDIA)
                            .type(type)
                            .text(tableData)
                            .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                            .order(chunkOrder++)
                            .metadata(meta)
                            .build());
                }
            } else if (tagName.equals("figure") || element.hasClass("thumb") || tagName.equals("img") || element.hasClass("gallerybox")) {
                org.jsoup.select.Elements imgs = tagName.equals("img") ? new org.jsoup.select.Elements(element) : element.select("img");
                org.jsoup.nodes.Element captionEl = tagName.equals("img") ? null : element.selectFirst("figcaption, .thumbcaption, .gallerytext");
                String galleryCaption = captionEl != null ? captionEl.text() : null;
                ChunkType imageChunkType = element.hasClass("gallerybox") ? ChunkType.GALLERY : ChunkType.IMAGE;
                
                for (org.jsoup.nodes.Element img : imgs) {
                    String src = img.attr("src");
                    String originalUrl = getOriginalUrl(src);
                    if (originalUrl.isBlank() || !allowedImageUrls.contains(originalUrl)) continue;
                    
                    totalImagesProcessed++;
                    
                    String alt = img.attr("alt");
                    
                    byte[] imageBytes = null;
                    int maxRetries = 3;
                    
                    if (!skipImageDownloads) {
                        for (int retry = 0; retry <= maxRetries; retry++) {
                            try {
                                acquireRateLimit();
                                imageBytes = webClient.get()
                                        .uri(originalUrl)
                                        .retrieve()
                                        .bodyToMono(byte[].class)
                                        .block();
                                break; // Success
                            } catch (org.springframework.web.reactive.function.client.WebClientResponseException.TooManyRequests e) {
                                long retryAfterSecs = 15; // default 15s pause
                                java.util.List<String> retryHeaders = e.getHeaders().get(org.springframework.http.HttpHeaders.RETRY_AFTER);
                                if (retryHeaders != null && !retryHeaders.isEmpty()) {
                                    try {
                                        retryAfterSecs = Long.parseLong(retryHeaders.get(0));
                                    } catch (NumberFormatException ignored) {}
                                }
                                
                                // Globally pause all image downloads
                                pauseUntilTime.set(System.currentTimeMillis() + (retryAfterSecs * 1000));
                                
                                if (retry == maxRetries) {
                                    log.warn("Failed to download image (429 Too Many Requests) after {} retries: {}", maxRetries, originalUrl);
                                    skipImageDownloads = true; // Skip downloading any more images for this Wikipedia page
                                    imagesSkippedRateLimit++;
                                }
                            } catch (Exception e) {
                                log.warn("Failed to download image for vision processing: {} - {}", originalUrl, e.getMessage());
                                break; // Don't retry on other errors (like 404)
                            }
                        }
                    } else {
                        imagesSkippedRateLimit++;
                    }
                    String visionDenseText = null;
                    if (imageBytes != null && imageBytes.length > 0) {
                        imagesDownloaded++;
                        try {
                            MessageDigest digest = MessageDigest.getInstance("SHA-256");
                            byte[] hashBytes = digest.digest(imageBytes);
                            String hash = HexFormat.of().formatHex(hashBytes);
                            String cacheKey = "vision:img:" + hash;

                            String cachedJson = redisTemplate.opsForValue().get(cacheKey);
                            if (cachedJson != null) {
                                SemanticImage cachedImage = objectMapper.readValue(cachedJson, SemanticImage.class);
                                visionDenseText = cachedImage.toDenseEmbeddingText();
                            } else {
                                String contextText = (galleryCaption != null && !galleryCaption.isBlank()) ? galleryCaption : alt;
                                SemanticImage semanticImage = imageVisionService.describeImage(imageBytes, "image/jpeg", contextText).block();
                                if (semanticImage != null) {
                                    visionDenseText = semanticImage.toDenseEmbeddingText();
                                    redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(semanticImage));
                                }
                            }
                        } catch (Exception e) {
                            log.error("Vision processing failed for image: {}", originalUrl, e);
                        }
                    }
                    
                    if (visionDenseText == null) {
                        captionOnlyChunks++;
                    }

                    String safeAltText = alt != null ? alt : "";
                    String safeGalleryCaption = galleryCaption != null ? galleryCaption : "";
                    String caption = (safeAltText + "\n" + safeGalleryCaption).trim();

                    Map<String, Object> imgMetadata = new HashMap<>(baseMetadata);
                    imgMetadata.put("imageUrl", originalUrl);
                    imgMetadata.put("thumbnailUrl", src);
                    imgMetadata.put("altText", safeAltText);
                    imgMetadata.put("galleryCaption", safeGalleryCaption);
                    if (visionDenseText != null) {
                        imgMetadata.put("visionCaption", visionDenseText);
                    }
                    imgMetadata.put("caption", caption);
                    imgMetadata.put("htmlTag", tagName);
                    imgMetadata.put("figureIndex", imgCount);

                    String finalIndexedText = caption;
                    if (visionDenseText != null && !visionDenseText.isBlank()) {
                        finalIndexedText = visionDenseText + "\n\nWikipedia Context:\n" + caption;
                    }

                    String semanticId = pageTitle.replace(" ", "_") + (imageChunkType == ChunkType.GALLERY ? ":gal" : ":img") + imgCount++;

                    chunks.add(SemanticChunk.builder()
                            .semanticId(semanticId)
                            .sourceType(SourceType.WIKIPEDIA)
                            .type(imageChunkType)
                            .text(finalIndexedText.trim())
                            .sectionPath(buildSectionPath(currentH2, currentH3, currentH4))
                            .order(chunkOrder++)
                            .metadata(imgMetadata)
                            .build());
                }
            }
        }
        
        log.info("\n--- Wikipedia Image Summary ---\n" +
                 "Images found (allowed): {}\n" +
                 "Downloaded: {}\n" +
                 "Skipped after rate limit: {}\n" +
                 "Caption-only chunks: {}\n" +
                 "-------------------------------",
                 totalImagesProcessed, imagesDownloaded, imagesSkippedRateLimit, captionOnlyChunks);
        
        return chunks;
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

    private static class ImageCandidate {
        String url;
        double score;
        String sectionPath;
        ImageCandidate(String url, double score, String sectionPath) {
            this.url = url;
            this.score = score;
            this.sectionPath = sectionPath;
        }
    }

    private java.util.Set<String> extractTopImageUrls(org.jsoup.select.Elements elements) {
        String currentH2 = null, currentH3 = null, currentH4 = null;
        boolean hasSeenH2 = false;
        
        List<ImageCandidate> candidates = new ArrayList<>();
        int totalImages = 0;
        
        for (org.jsoup.nodes.Element element : elements) {
            String tagName = element.tagName().toLowerCase();
            
            if (tagName.equals("h2")) {
                currentH2 = element.text(); currentH3 = null; currentH4 = null;
                hasSeenH2 = true;
            } else if (tagName.equals("h3")) {
                currentH3 = element.text(); currentH4 = null;
            } else if (tagName.equals("h4")) {
                currentH4 = element.text();
            }
            
            if (element.parents().stream().anyMatch(p -> p.is("table.infobox, table.wikitable, figure, div.thumb, dl, blockquote, li.gallerybox"))) {
                if (!(tagName.equals("img") && element.parents().stream().anyMatch(p -> p.hasClass("infobox")))) {
                    continue;
                }
            }

            if (tagName.equals("figure") || element.hasClass("thumb") || tagName.equals("img") || element.hasClass("gallerybox")) {
                org.jsoup.select.Elements imgs = tagName.equals("img") ? new org.jsoup.select.Elements(element) : element.select("img");
                org.jsoup.nodes.Element captionEl = tagName.equals("img") ? null : element.selectFirst("figcaption, .thumbcaption, .gallerytext");
                String galleryCaption = captionEl != null ? captionEl.text() : null;
                boolean isInfobox = tagName.equals("img") && element.parents().stream().anyMatch(p -> p.hasClass("infobox"));
                
                String sectionPath = buildSectionPath(currentH2, currentH3, currentH4);
                
                for (org.jsoup.nodes.Element img : imgs) {
                    String src = img.attr("src");
                    String originalUrl = getOriginalUrl(src);
                    if (originalUrl.isBlank()) continue;
                    
                    totalImages++;
                    
                    String alt = img.attr("alt");
                    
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
                    
                    String lowerUrl = originalUrl.toLowerCase();
                    if (lowerUrl.contains("icon") || lowerUrl.contains("logo") || lowerUrl.contains("20px-") || lowerUrl.contains("px-")) {
                        score -= 500;
                    }
                    
                    candidates.add(new ImageCandidate(originalUrl, score, sectionPath));
                }
            }
        }
        
        candidates.sort((a, b) -> Double.compare(b.score, a.score));
        
        int targetMaxImages = Math.min(12, Math.max(6, totalImages / 3));
        
        java.util.Set<String> selectedUrls = new java.util.HashSet<>();
        Map<String, Integer> sectionCounts = new HashMap<>();
        
        for (ImageCandidate c : candidates) {
            int count = sectionCounts.getOrDefault(c.sectionPath, 0);
            if (count < 2 || c.score >= 1000) { // allow infoboxes to bypass section limits
                selectedUrls.add(c.url);
                sectionCounts.put(c.sectionPath, count + 1);
            }
            if (selectedUrls.size() >= targetMaxImages) {
                break;
            }
        }
        
        return selectedUrls;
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
                md.append(" ").append(cell.text().replace("|", "\\|")).append(" |");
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
                String key = th.text().trim();
                String value = td.text().trim();
                if (!key.isEmpty() && !value.isEmpty()) {
                    md.append("**").append(key).append("**: ").append(value).append("\n");
                }
            }
        }
        return md.toString();
    }
}
