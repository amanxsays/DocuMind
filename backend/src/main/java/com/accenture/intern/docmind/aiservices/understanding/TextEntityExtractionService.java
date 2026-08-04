package com.accenture.intern.docmind.aiservices.understanding;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import com.accenture.intern.docmind.aiservices.knowledge.EntityClassifier;

import java.util.*;
import java.util.regex.*;
import java.util.stream.Collectors;

/**
 * Deterministic, zero-LLM entity extractor.
 *
 * Extracts entities, topics, objects and technologies from a text chunk using
 * purely heuristic/regex rules — no AI calls, no rate limits, no cost.
 *
 * Strategy
 * --------
 * 1. Capitalised proper-noun phrases (≥2 chars, max 4 tokens) → entities
 * 2. Title-case nouns preceded by known tech/domain keywords → technologies
 * 3. Common domain/topic terms extracted from a curated seed list         → topics
 * 4. Noun-like words that are not proper nouns and not stop-words         → objects
 * 5. Relationships: kept as empty list (requires deeper NLP; left for future)
 */
@Slf4j
@Service
public class TextEntityExtractionService {

    // --- regex: capitalised multi-word phrases (proper nouns) ---------------
    private static final Pattern PROPER_NOUN_PHRASE =
            Pattern.compile("\\b([A-Z][a-z]+(?:[ \\t]+[A-Z][a-z]+){0,3})\\b");

    // --- regex: all-caps abbreviations (e.g. REST, JWT, API, SQL) -----------
    private static final Pattern ACRONYM =
            Pattern.compile("\\b([A-Z]{2,8})\\b");

    // --- regex: camelCase / PascalCase identifiers (code symbols) -----------
    private static final Pattern CAMEL_CASE =
            Pattern.compile("\\b([A-Z][a-z]+(?:[A-Z][a-z]+)+)\\b");

    // --- tech keyword prefixes that tag what follows as a technology --------
    private static final Set<String> TECH_PREFIXES = Set.of(
            "using", "with", "via", "built on", "powered by",
            "framework", "library", "api", "sdk", "tool",
            "database", "platform", "engine", "runtime", "protocol",
            "language", "algorithm", "model"
    );

    // --- common stop-words to exclude from object list ----------------------
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "was", "were", "be", "been",
            "being", "have", "has", "had", "do", "does", "did", "will",
            "would", "could", "should", "may", "might", "must", "shall",
            "can", "need", "dare", "ought", "used", "also", "then",
            "than", "that", "this", "these", "those", "it", "its",
            "he", "she", "they", "we", "you", "i", "me", "him", "her",
            "us", "them", "my", "your", "his", "our", "their",
            "which", "who", "whom", "whose", "what", "when", "where",
            "why", "how", "all", "each", "every", "both", "few", "more",
            "most", "other", "some", "such", "no", "nor", "not", "only",
            "same", "so", "yet", "either", "neither", "once",
            "at", "by", "for", "from", "in", "into", "of", "on", "or",
            "and", "but", "as", "up", "out", "if", "about", "after",
            "before", "between", "through", "during", "to", "with"
    );

    // --- curated domain topic seeds -----------------------------------------
    private static final Map<String, List<String>> TOPIC_SEEDS = buildTopicSeeds();

    private static Map<String, List<String>> buildTopicSeeds() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("Machine Learning",       List.of("neural", "model", "training", "prediction", "classification", "regression", "supervised", "unsupervised", "deep learning", "gradient"));
        m.put("Software Engineering",   List.of("design pattern", "refactoring", "clean code", "solid", "architecture", "microservice", "api", "rest", "crud", "interface"));
        m.put("Database",               List.of("sql", "query", "schema", "table", "index", "join", "transaction", "postgres", "mysql", "mongodb", "nosql", "orm"));
        m.put("Spring Framework",       List.of("spring boot", "bean", "autowired", "dependency injection", "ioc", "controller", "service", "repository", "jpa", "hibernate"));
        m.put("Security",               List.of("authentication", "authorization", "jwt", "oauth", "encrypt", "decrypt", "token", "ssl", "tls", "firewall", "vulnerability"));
        m.put("Cloud Computing",        List.of("aws", "azure", "gcp", "kubernetes", "docker", "container", "serverless", "lambda", "s3", "ec2", "cloud"));
        m.put("Natural Language Processing", List.of("nlp", "embedding", "tokenizer", "transformer", "bert", "gpt", "llm", "sentiment", "entity", "named entity"));
        m.put("History",                List.of("century", "war", "empire", "dynasty", "revolution", "ancient", "medieval", "colonial", "independence", "treaty"));
        m.put("Science",                List.of("hypothesis", "experiment", "theory", "atom", "molecule", "quantum", "physics", "chemistry", "biology", "cell"));
        m.put("Sports",                 List.of("goal", "match", "player", "team", "tournament", "championship", "league", "score", "athlete", "coach", "transfer"));
        m.put("Cinema & Media",         List.of("film", "movie", "director", "actor", "scene", "character", "plot", "box office", "sequel", "franchise"));
        m.put("Economics & Finance",    List.of("gdp", "inflation", "interest rate", "stock", "bond", "market", "investment", "revenue", "profit", "loss", "budget"));
        return Collections.unmodifiableMap(m);
    }

    /**
     * Synchronous, deterministic extraction — no LLM, no network call.
     */
    public SemanticChunkMetadata extractEntities(String chunkText) {
        if (chunkText == null || chunkText.isBlank()) {
            return new SemanticChunkMetadata(List.of(), List.of(), List.of(), List.of(), List.of());
        }

        String lower = chunkText.toLowerCase(Locale.ENGLISH);

        // 1. Entities = proper noun phrases + acronyms.
        //    Concept stop-word filter applied: generic terms like "career", "history",
        //    "world", "player" are excluded here so they never become knowledge nodes.
        Set<String> entitiesSet = new LinkedHashSet<>();
        Matcher pnMatcher = PROPER_NOUN_PHRASE.matcher(chunkText);
        while (pnMatcher.find()) {
            String phrase = pnMatcher.group(1).trim();
            if (phrase.length() > 2
                    && !isStopWord(phrase)
                    && !EntityClassifier.isConceptStopWord(phrase)) {
                entitiesSet.add(phrase);
            }
        }
        // Acronyms: require ≥3 chars to avoid noise ("In", "At", "He")
        Matcher acMatcher = ACRONYM.matcher(chunkText);
        while (acMatcher.find()) {
            String ac = acMatcher.group(1);
            if (ac.length() >= 3 && ac.length() <= 8) entitiesSet.add(ac);
        }

        // 2. Technologies = CamelCase identifiers + things after tech prefixes
        Set<String> techSet = new LinkedHashSet<>();
        Matcher ccMatcher = CAMEL_CASE.matcher(chunkText);
        while (ccMatcher.find()) {
            techSet.add(ccMatcher.group(1));
        }
        for (String prefix : TECH_PREFIXES) {
            int idx = lower.indexOf(prefix);
            while (idx != -1) {
                int start = idx + prefix.length();
                // skip whitespace
                while (start < chunkText.length() && chunkText.charAt(start) == ' ') start++;
                // grab up to 4 words
                String[] rest = chunkText.substring(start).split("\\s+", 5);
                StringBuilder phrase = new StringBuilder();
                for (int i = 0; i < Math.min(3, rest.length); i++) {
                    String word = rest[i].replaceAll("[^a-zA-Z0-9.#+-]", "");
                    if (word.isEmpty()) break;
                    if (phrase.length() > 0) phrase.append(" ");
                    phrase.append(word);
                    // stop at punctuation
                    if (rest[i].endsWith(".") || rest[i].endsWith(",")) break;
                }
                String phraseStr = phrase.toString().trim();
                if (phraseStr.length() > 1) techSet.add(phraseStr);
                idx = lower.indexOf(prefix, idx + 1);
            }
        }

        // 3. Topics = seed-based matching
        List<String> topicList = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : TOPIC_SEEDS.entrySet()) {
            for (String keyword : entry.getValue()) {
                if (lower.contains(keyword)) {
                    topicList.add(entry.getKey());
                    break; // one match per topic is enough
                }
            }
        }

        // 4. Objects = significant nouns that aren't proper nouns or stop words
        //    Simple heuristic: lowercase words ≥5 chars, not stop words, freq ≥ 2
        Map<String, Integer> wordFreq = new LinkedHashMap<>();
        String[] tokens = lower.split("[^a-z]+");
        for (String token : tokens) {
            if (token.length() >= 5 && !STOP_WORDS.contains(token)) {
                wordFreq.merge(token, 1, Integer::sum);
            }
        }
        List<String> objectList = wordFreq.entrySet().stream()
                .filter(e -> e.getValue() >= 2)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(15)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());

        return new SemanticChunkMetadata(
                limit(new ArrayList<>(entitiesSet), 30),
                limit(topicList, 10),
                limit(objectList, 15),
                limit(new ArrayList<>(techSet), 20),
                List.of()  // relationships: deterministic extraction not meaningful here
        );
    }

    private boolean isStopWord(String phrase) {
        return STOP_WORDS.contains(phrase.toLowerCase(Locale.ENGLISH));
    }

    private List<String> limit(List<String> list, int max) {
        return list.size() <= max ? list : list.subList(0, max);
    }
}
