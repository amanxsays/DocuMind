package com.accenture.intern.docmind.aiservices.chat;

import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;
import org.springframework.stereotype.Service;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.concurrent.TimeUnit;
import java.text.Normalizer;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PostConstruct;

@Service
public class TranslationPreprocessorImpl implements QueryPreprocessor {

    private static final Logger log = LoggerFactory.getLogger(TranslationPreprocessorImpl.class);
    
    private LanguageDetector detector;
    private final ChatClient chatClient;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public TranslationPreprocessorImpl(ChatClient.Builder chatClientBuilder, StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.chatClient = chatClientBuilder.build();
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void init() {
        log.info("Initializing Lingua Language Detector...");
        this.detector = LanguageDetectorBuilder.fromAllLanguages().build();
        log.info("Lingua Language Detector initialized successfully.");
    }

    @Override
    public PreprocessedQuery process(String query) {
        if (query == null || query.trim().isEmpty()) {
            return new PreprocessedQuery(query, query, "UNKNOWN", false);
        }

        // 1. Normalize
        String normalizedQuery = normalize(query);

        // 2. Cache Check
        String cacheKey = "query-prep:" + normalizedQuery;
        try {
            String cached = redisTemplate.opsForValue().get(cacheKey);
            if (cached != null) {
                log.info("Cache hit for query: {}", normalizedQuery);
                Map<String, Object> map = objectMapper.readValue(cached, Map.class);
                return new PreprocessedQuery(
                        query,
                        (String) map.get("retrievalQuery"),
                        (String) map.get("detectedLanguage"),
                        (Boolean) map.get("translated")
                );
            }
        } catch (Exception e) {
            log.warn("Failed to read from cache: {}", e.getMessage());
        }

        // 3. Fast Language Detection
        Language detectedLang = detector.detectLanguageOf(normalizedQuery);
        String langStr = detectedLang != null ? detectedLang.name() : "UNKNOWN";

        PreprocessedQuery result;

        if (detectedLang == Language.ENGLISH || detectedLang == Language.UNKNOWN || detectedLang == null) {
            // High confidence English or too ambiguous (skip translation)
            log.info("Language detected as {}, skipping translation.", langStr);
            result = new PreprocessedQuery(query, normalizedQuery, langStr, false);
        } else {
            // Non-English / Mixed
            log.info("Language detected as {}. Calling Translation Agent.", langStr);
            result = translateWithLLM(query, normalizedQuery, langStr);
        }

        // 4. Cache Result
        try {
            String jsonToCache = objectMapper.writeValueAsString(Map.of(
                    "retrievalQuery", result.getRetrievalQuery(),
                    "detectedLanguage", result.getDetectedLanguage(),
                    "translated", result.isTranslated()
            ));
            redisTemplate.opsForValue().set(cacheKey, jsonToCache, 7, TimeUnit.DAYS);
        } catch (Exception e) {
            log.warn("Failed to write to cache: {}", e.getMessage());
        }

        return result;
    }

    private PreprocessedQuery translateWithLLM(String originalQuery, String normalizedQuery, String langStr) {
        try {
            String prompt = "You are a query translation agent for a semantic search engine. " +
                            "The user's query may be in another language or mixed languages. " +
                            "Translate it to clear, search-optimized English. " +
                            "Return ONLY a valid JSON object exactly like this: {\"translated\": true, \"retrievalQuery\": \"<english translation>\"}. " +
                            "Do not include markdown blocks or any other text. " +
                            "Query to translate: " + normalizedQuery;

            String response = chatClient.prompt(prompt).call().content();
            
            // Clean up possible markdown code blocks if the LLM adds them
            if (response != null) {
                response = response.replaceAll("```json", "").replaceAll("```", "").trim();
            }

            Map<String, Object> responseMap = objectMapper.readValue(response, Map.class);
            String englishQuery = (String) responseMap.get("retrievalQuery");
            boolean isTranslated = (Boolean) responseMap.get("translated");

            return new PreprocessedQuery(originalQuery, englishQuery, langStr, isTranslated);
        } catch (Exception e) {
            log.error("Translation Agent failed: {}", e.getMessage());
            // Fallback to original query if translation fails
            return new PreprocessedQuery(originalQuery, normalizedQuery, langStr, false);
        }
    }

    private String normalize(String query) {
        String normalized = Normalizer.normalize(query, Normalizer.Form.NFC);
        return normalized.trim().replaceAll("\\s+", " ");
    }
}
