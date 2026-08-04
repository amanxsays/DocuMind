package com.accenture.intern.docmind.aiservices.knowledge;

import java.util.*;
import java.util.regex.*;

/**
 * Deterministic alias extractor — zero LLM, zero network calls.
 *
 * Two alias sources:
 *  1. REGEX   — inline pattern "Full Name (ABBR)" extracted from chunk text
 *  2. DICTIONARY — built-in map of ~100 common tech/domain abbreviations
 */
public final class AliasExtractorUtil {

    private AliasExtractorUtil() {}

    /** Matches patterns like "Dependency Injection (DI)" or "Large Language Model (LLM)" */
    private static final Pattern INLINE_ALIAS_PATTERN =
            Pattern.compile("([A-Z][\\w\\s]{2,50})\\s+\\(([A-Z][A-Z0-9]{1,7})\\)");

    /**
     * Built-in abbreviation dictionary.
     * Key = abbreviation (uppercase), Value = canonical expanded form.
     */
    public static final Map<String, String> ABBREVIATION_DICTIONARY;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        // Software / Architecture
        m.put("DI",    "Dependency Injection");
        m.put("IOC",   "Inversion of Control");
        m.put("OOP",   "Object-Oriented Programming");
        m.put("AOP",   "Aspect-Oriented Programming");
        m.put("MVC",   "Model View Controller");
        m.put("MVP",   "Model View Presenter");
        m.put("MVVM",  "Model View ViewModel");
        m.put("DAO",   "Data Access Object");
        m.put("DTO",   "Data Transfer Object");
        m.put("ORM",   "Object-Relational Mapping");
        m.put("CRUD",  "Create Read Update Delete");
        m.put("SOLID", "Single Responsibility Open Closed Liskov Substitution Interface Segregation Dependency Inversion");
        m.put("TDD",   "Test-Driven Development");
        m.put("BDD",   "Behavior-Driven Development");
        m.put("CI",    "Continuous Integration");
        m.put("CD",    "Continuous Delivery");
        // Web / API
        m.put("REST",  "Representational State Transfer");
        m.put("HTTP",  "HyperText Transfer Protocol");
        m.put("HTTPS", "HyperText Transfer Protocol Secure");
        m.put("API",   "Application Programming Interface");
        m.put("SDK",   "Software Development Kit");
        m.put("JSON",  "JavaScript Object Notation");
        m.put("XML",   "Extensible Markup Language");
        m.put("HTML",  "HyperText Markup Language");
        m.put("CSS",   "Cascading Style Sheets");
        m.put("DOM",   "Document Object Model");
        m.put("CORS",  "Cross-Origin Resource Sharing");
        m.put("JWT",   "JSON Web Token");
        m.put("OAUTH", "Open Authorization");
        m.put("SAML",  "Security Assertion Markup Language");
        m.put("SSO",   "Single Sign-On");
        m.put("SSL",   "Secure Sockets Layer");
        m.put("TLS",   "Transport Layer Security");
        // Database
        m.put("SQL",   "Structured Query Language");
        m.put("ACID",  "Atomicity Consistency Isolation Durability");
        m.put("CAP",   "Consistency Availability Partition Tolerance");
        m.put("OLTP",  "Online Transaction Processing");
        m.put("OLAP",  "Online Analytical Processing");
        m.put("ETL",   "Extract Transform Load");
        // AI / ML
        m.put("ML",    "Machine Learning");
        m.put("DL",    "Deep Learning");
        m.put("NLP",   "Natural Language Processing");
        m.put("LLM",   "Large Language Model");
        m.put("RAG",   "Retrieval-Augmented Generation");
        m.put("RL",    "Reinforcement Learning");
        m.put("CNN",   "Convolutional Neural Network");
        m.put("RNN",   "Recurrent Neural Network");
        m.put("GAN",   "Generative Adversarial Network");
        m.put("NER",   "Named Entity Recognition");
        m.put("POS",   "Part Of Speech");
        m.put("TF",    "TensorFlow");
        m.put("CV",    "Computer Vision");
        // Cloud / Infra
        m.put("AWS",   "Amazon Web Services");
        m.put("GCP",   "Google Cloud Platform");
        m.put("K8S",   "Kubernetes");
        m.put("VM",    "Virtual Machine");
        m.put("IAM",   "Identity and Access Management");
        m.put("VPC",   "Virtual Private Cloud");
        m.put("CDN",   "Content Delivery Network");
        m.put("LB",    "Load Balancer");
        m.put("MQ",    "Message Queue");
        // Languages / Runtimes
        m.put("JS",    "JavaScript");
        m.put("TS",    "TypeScript");
        m.put("PY",    "Python");
        m.put("JVM",   "Java Virtual Machine");
        m.put("JDK",   "Java Development Kit");
        m.put("JRE",   "Java Runtime Environment");
        m.put("NPM",   "Node Package Manager");
        // Spring-specific
        m.put("JPA",   "Jakarta Persistence API");
        m.put("AOP",   "Aspect-Oriented Programming");
        // General
        m.put("UI",    "User Interface");
        m.put("UX",    "User Experience");
        m.put("OS",    "Operating System");
        m.put("CPU",   "Central Processing Unit");
        m.put("GPU",   "Graphics Processing Unit");
        m.put("RAM",   "Random Access Memory");
        m.put("SSD",   "Solid State Drive");
        m.put("IDE",   "Integrated Development Environment");
        m.put("CLI",   "Command Line Interface");
        m.put("GUI",   "Graphical User Interface");
        ABBREVIATION_DICTIONARY = Collections.unmodifiableMap(m);
    }

    public record AliasResult(String alias, String source) {}

    /**
     * Extract aliases from chunk text using inline regex pattern.
     * Returns a map of: expanded form → list of aliases found
     *
     * Example:
     *   "Dependency Injection (DI)" → {"Dependency Injection" → [AliasResult("DI", "REGEX")]}
     */
    public static Map<String, List<AliasResult>> extractFromText(String text) {
        Map<String, List<AliasResult>> results = new LinkedHashMap<>();
        if (text == null || text.isBlank()) return results;

        Matcher m = INLINE_ALIAS_PATTERN.matcher(text);
        while (m.find()) {
            String fullName = m.group(1).trim();
            String abbrev   = m.group(2).trim();
            results.computeIfAbsent(fullName, k -> new ArrayList<>())
                   .add(new AliasResult(abbrev, "REGEX"));
            // Reverse: also register the abbreviation → full name
            results.computeIfAbsent(abbrev, k -> new ArrayList<>())
                   .add(new AliasResult(fullName, "REGEX"));
        }
        return results;
    }

    /**
     * Look up a term in the built-in dictionary.
     * Returns an AliasResult if the term is a known abbreviation, else empty.
     */
    public static Optional<AliasResult> lookupDictionary(String term) {
        if (term == null) return Optional.empty();
        String upper = term.trim().toUpperCase();
        String expanded = ABBREVIATION_DICTIONARY.get(upper);
        if (expanded != null) {
            return Optional.of(new AliasResult(expanded, "DICTIONARY"));
        }
        return Optional.empty();
    }

    /** Normalize a string for use as a lookup key: lowercase, trim, collapse spaces. */
    public static String normalize(String input) {
        if (input == null) return "";
        return input.toLowerCase(Locale.ENGLISH).trim().replaceAll("\\s+", " ");
    }
}
