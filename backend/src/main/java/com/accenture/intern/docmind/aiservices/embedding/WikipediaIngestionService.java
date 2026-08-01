package com.accenture.intern.docmind.aiservices.embedding;

import com.accenture.intern.docmind.aiservices.embedding.parser.WikipediaParser;
import com.accenture.intern.docmind.dto.context.SemanticChunk;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class WikipediaIngestionService {

    private final WebClient webClient;
    private final ObjectMapper objectMapper;

    public WikipediaIngestionService(WebClient.Builder webClientBuilder, ObjectMapper objectMapper) {
        this.webClient = webClientBuilder
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(100 * 1024 * 1024))
                .build();
        this.objectMapper = objectMapper;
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
        Document doc = Jsoup.parse(html);
        WikipediaParser parser = new WikipediaParser();
        return parser.parse(doc, pageTitle, categories);
    }
}
