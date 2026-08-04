package com.accenture.intern.docmind.aiservices.knowledge;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Classifies a named entity string into a semantic type AND provides
 * a type-based importance weight.
 *
 * DESIGN PHILOSOPHY (v2)
 * ──────────────────────
 * The old design used a large CONCEPT_STOP_WORDS list (300+ entries) and
 * domain-specific seed dictionaries (KNOWN_LOCATIONS, ORG_SUFFIXES, etc.)
 * to filter out "bad" entities before they became knowledge nodes.
 *
 * This approach breaks when documents change domain (sports → medical → legal).
 * The stopword list would grow forever.
 *
 * NEW DESIGN: Score, don't filter.
 * ─────────────────────────────────
 * - CONCEPT_STOP_WORDS is kept to ~40 STRUCTURAL words: pronouns, document
 *   layout terms (section, figure, table), and purely functional words that
 *   have no semantic meaning in ANY domain.
 * - Everything else can become a KnowledgeNode.
 * - Whether a node is HIGHLIGHTED is decided by its importanceScore, which
 *   is computed from statistics (mention count, document frequency,
 *   relationship degree) — NOT from its type.
 * - Classification is lightweight (5 types) and used only as a weak prior
 *   in the importance formula, not as a gate.
 *
 * Types:
 *   PERSON        Cristiano Ronaldo, Tony Stark, Albert Einstein
 *   ORGANIZATION  Real Madrid, Marvel Studios, OpenAI, IIT Dharwad
 *   LOCATION      Portugal, New York, Dharwad, São Paulo
 *   TECHNOLOGY    Spring Boot, Redis, TensorFlow, BERT, Linux kernel
 *   CONCEPT       everything else that is a meaningful named thing
 */
public final class EntityClassifier {

    private EntityClassifier() {}

    // ─────────────────────────────────────────────────────────────────────────
    // STRUCTURAL STOP-WORDS (~40)
    // Only words that are NEVER meaningful entities in ANY domain go here.
    // "football" does NOT go here — it IS a meaningful entity in sports docs.
    // "enzyme"  does NOT go here — it IS a meaningful entity in biology docs.
    // ─────────────────────────────────────────────────────────────────────────
    public static final Set<String> CONCEPT_STOP_WORDS = new HashSet<>(Arrays.asList(
        // Pronouns / determiners
        "this", "that", "these", "those", "which", "what", "who", "whom",
        "he", "she", "it", "they", "we", "you", "i",

        // Document layout / structure words
        "section", "chapter", "figure", "table", "appendix", "page",
        "note", "notes", "example", "see", "above", "below",
        "introduction", "conclusion", "summary", "overview", "background",
        "references", "bibliography", "index",

        // Pure connectives / functional words that slip past the stop-word list
        "also", "however", "therefore", "although", "moreover", "furthermore",
        "additionally", "subsequently", "meanwhile", "consequently",
        "etc", "e.g", "i.e", "since", "while", "because", "unless", "until",
        "whereas", "despite",

        // Numbers and date fragments that become "entities"
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"
    ));

    // ─────────────────────────────────────────────────────────────────────────
    // Lightweight classification patterns
    // Goal: assign a rough type as a weak prior for the importance formula.
    // Wrong type is NOT catastrophic — importance score is the real gate.
    // ─────────────────────────────────────────────────────────────────────────

    // CamelCase: SpringBoot, TensorFlow, ReactJS, ChatGPT
    private static final Pattern CAMEL_CASE =
            Pattern.compile("[A-Z][a-z]+(?:[A-Z][a-z0-9]+)+");

    // ALL_CAPS acronyms 2-6 chars: FIFA, API, NASA, JWT, SQL
    private static final Pattern ACRONYM =
            Pattern.compile("[A-Z]{2,6}");

    // Multi-word proper noun: "Cristiano Ronaldo", "Real Madrid", "São Paulo"
    private static final Pattern MULTI_WORD_PROPER =
            Pattern.compile("[A-Z][a-zA-Zà-öø-ÿ]+(?:\\s+[A-Z][a-zA-Zà-öø-ÿ]+)+");

    /**
     * Returns true if the term is a structural stop-word that should
     * NEVER become a knowledge node in any domain.
     */
    public static boolean isConceptStopWord(String term) {
        if (term == null || term.isBlank()) return true;
        return CONCEPT_STOP_WORDS.contains(term.toLowerCase(Locale.ENGLISH).trim());
    }

    /**
     * Lightweight 5-type classifier.
     * Used as a weak prior in the importance formula only — NOT as a hard gate.
     */
    public static String classify(String term) {
        if (term == null || term.isBlank()) return "CONCEPT";

        String trimmed = term.trim();

        // TECHNOLOGY: CamelCase identifiers or ALL-CAPS acronyms
        if (CAMEL_CASE.matcher(trimmed).matches()) return "TECHNOLOGY";
        if (ACRONYM.matcher(trimmed).matches())    return "TECHNOLOGY";

        // PERSON or ORGANIZATION: multi-word proper nouns
        // We make a simple heuristic: if exactly 2-3 words, lean PERSON;
        // if contains an org indicator token, lean ORGANIZATION.
        // Otherwise default to CONCEPT — the importance score handles the rest.
        if (MULTI_WORD_PROPER.matcher(trimmed).matches()) {
            String lower = trimmed.toLowerCase(Locale.ENGLISH);
            // Very lightweight org signals — intentionally small list
            if (lower.endsWith(" fc") || lower.endsWith(" cf") || lower.endsWith(" sc")
                    || lower.contains(" university") || lower.contains(" institute")
                    || lower.contains(" studios") || lower.contains(" labs")
                    || lower.contains(" inc") || lower.contains(" ltd")
                    || lower.contains(" corp") || lower.contains(" foundation")) {
                return "ORGANIZATION";
            }
            // Default multi-word proper nouns to PERSON (most common case)
            return "PERSON";
        }

        // Single capitalized word → LOCATION if it's a known geographic indicator,
        // otherwise CONCEPT. We keep this minimal — importance scoring handles ranking.
        return "CONCEPT";
    }

    /**
     * Type-based importance weight — used as ONE input to the composite
     * importance score, NOT as a standalone gate.
     *
     * UNKNOWN removed. Every type gets a reasonable weight because
     * importance is decided by statistics, not by type alone.
     *
     * Score < highlight threshold → not highlighted.
     * Score ≥ highlight threshold → highlighted.
     * The threshold lives in LlmWorkerService, not here.
     */
    public static double typeWeight(String type) {
        return switch (type == null ? "CONCEPT" : type) {
            case "PERSON"       -> 1.00;
            case "ORGANIZATION" -> 1.00;
            case "LOCATION"     -> 0.90;
            case "TECHNOLOGY"   -> 0.85;
            case "CONCEPT"      -> 0.65;
            default             -> 0.50;  // Fallback — not zero, statistics decide the rest
        };
    }
}
