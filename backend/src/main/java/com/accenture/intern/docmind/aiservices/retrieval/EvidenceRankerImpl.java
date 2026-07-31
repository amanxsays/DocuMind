package com.accenture.intern.docmind.aiservices.retrieval;

import com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate;
import com.accenture.intern.docmind.dto.retrieval.RankingExplanation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class EvidenceRankerImpl implements EvidenceRanker {

    // Maximum total images to pass to the cross-encoder
    private static final int MAX_TOTAL_IMAGES = 15;
    
    // Maximum images to take per source document
    private static final int MAX_PER_DOCUMENT = 3;

    // Priority tiers — higher number = higher priority in sorting
    private static final int PRIORITY_UNRELATED = 0;     // ⭐   Everything else
    private static final int PRIORITY_TOPIC_MATCH = 1;   // ⭐⭐  Same topic / keyword overlap
    private static final int PRIORITY_DOC_MATCH = 2;     // ⭐⭐⭐ Same document as text retrieval

    // Minimum word length to consider for topic matching (skip "the", "of", "a", etc.)
    private static final int MIN_KEYWORD_LENGTH = 3;

    // Common stop words to exclude from topic matching
    private static final Set<String> STOP_WORDS = Set.of(
        "the", "and", "for", "with", "from", "that", "this", "are", "was", "were",
        "has", "have", "had", "not", "but", "all", "can", "her", "his", "its",
        "our", "their", "will", "been", "being", "does", "did", "into", "about",
        "past", "conversation", "image", "pdf"
    );

    @Override
    public List<RetrievalCandidate> rank(List<RetrievalCandidate> textCandidates, List<RetrievalCandidate> visualCandidates) {
        int initialCount = visualCandidates.size();
        int rejectedByDiversity = 0;

        // Step 1: Collect winning document names and extract topic keywords
        Set<String> winningDocNames = new HashSet<>();
        Set<String> topicKeywords = new HashSet<>();

        for (RetrievalCandidate textCand : textCandidates) {
            String sourceName = (String) textCand.chunk().getMetadata().getOrDefault("sourceName", "");
            if (!sourceName.isEmpty()) {
                String normalized = sourceName.toLowerCase().trim();
                winningDocNames.add(normalized);
                
                // Extract meaningful keywords from document name for topic matching
                Arrays.stream(normalized.split("[\\s:,\\-_()]+"))
                    .filter(w -> w.length() >= MIN_KEYWORD_LENGTH)
                    .filter(w -> !STOP_WORDS.contains(w))
                    .forEach(topicKeywords::add);
            }
        }
        log.info("EvidenceRanker: Winning docs: {} | Topic keywords: {}", winningDocNames, topicKeywords);

        // Step 2: Sort by graduated priority, then by dense score within each tier
        List<RetrievalCandidate> rankedList = new ArrayList<>(visualCandidates);
        rankedList.sort((a, b) -> {
            int priorityA = computePriority(a, winningDocNames, topicKeywords);
            int priorityB = computePriority(b, winningDocNames, topicKeywords);
            
            if (priorityA != priorityB) {
                return Integer.compare(priorityB, priorityA); // Higher priority first
            }
            return Double.compare(b.finalScore(), a.finalScore()); // Then by dense score
        });

        // Step 3: Diversity filter — max K images per document
        List<RetrievalCandidate> diverseList = new ArrayList<>();
        Map<String, Integer> docCounts = new java.util.HashMap<>();
        
        for (RetrievalCandidate cand : rankedList) {
            String docName = (String) cand.chunk().getMetadata().getOrDefault("sourceName", "unknown");
            int count = docCounts.getOrDefault(docName, 0);
            
            if (count < MAX_PER_DOCUMENT) {
                int priority = computePriority(cand, winningDocNames, topicKeywords);
                String tierLabel = priority == PRIORITY_DOC_MATCH ? "⭐⭐⭐ DOC_MATCH" 
                                 : priority == PRIORITY_TOPIC_MATCH ? "⭐⭐ TOPIC_MATCH" 
                                 : "⭐ UNRELATED";
                
                RankingExplanation explanation = new RankingExplanation(
                    cand.finalScore(), 0, 0, 0, cand.finalScore(),
                    String.format("Dense: %.4f | Priority: %s", cand.finalScore(), tierLabel)
                );
                
                RetrievalCandidate updatedCandidate = new RetrievalCandidate(
                    cand.chunk(),
                    cand.semanticScore(),
                    cand.entityScore(),
                    cand.metadataScore(),
                    cand.sessionScore(),
                    cand.finalScore(),
                    cand.matchedEntities(),
                    explanation
                );
                
                diverseList.add(updatedCandidate);
                docCounts.put(docName, count + 1);
            } else {
                rejectedByDiversity++;
            }
            
            if (diverseList.size() >= MAX_TOTAL_IMAGES) {
                break;
            }
        }
        
        // Count per tier for logging
        long docMatches = diverseList.stream()
            .filter(c -> computePriority(c, winningDocNames, topicKeywords) == PRIORITY_DOC_MATCH).count();
        long topicMatches = diverseList.stream()
            .filter(c -> computePriority(c, winningDocNames, topicKeywords) == PRIORITY_TOPIC_MATCH).count();
        long unrelated = diverseList.size() - docMatches - topicMatches;

        log.info("EvidenceRanker Execution Summary:\n" +
                 "Retrieved image candidates: {}\n" +
                 "Winning text documents: {}\n" +
                 "Rejected by diversity (max {}/doc): {}\n" +
                 "Returned to Cross-Encoder: {} (⭐⭐⭐ doc_match={}, ⭐⭐ topic_match={}, ⭐ unrelated={})",
                 initialCount, winningDocNames, MAX_PER_DOCUMENT, rejectedByDiversity,
                 diverseList.size(), docMatches, topicMatches, unrelated);
                 
        for (int i = 0; i < diverseList.size(); i++) {
            RetrievalCandidate cand = diverseList.get(i);
            String docName = (String) cand.chunk().getMetadata().getOrDefault("sourceName", "unknown");
            int priority = computePriority(cand, winningDocNames, topicKeywords);
            String stars = priority == PRIORITY_DOC_MATCH ? "⭐⭐⭐" 
                         : priority == PRIORITY_TOPIC_MATCH ? "⭐⭐" : "⭐";
            log.info("Top {} - {} Doc: {} | Dense: {}", i + 1, stars, docName, String.format("%.4f", cand.finalScore()));
        }

        return diverseList;
    }

    /**
     * Computes a graduated priority level for an image candidate:
     * <ul>
     *   <li>Level 2 (⭐⭐⭐): Image is from the exact same document that text retrieval selected</li>
     *   <li>Level 1 (⭐⭐): Image's document name shares meaningful keywords with winning documents
     *       (handles cases like "lord shiva vol 2" matching text from "lord shiva")</li>
     *   <li>Level 0 (⭐): No relationship detected</li>
     * </ul>
     */
    private int computePriority(RetrievalCandidate candidate, Set<String> winningDocNames, Set<String> topicKeywords) {
        String docName = ((String) candidate.chunk().getMetadata().getOrDefault("sourceName", "")).toLowerCase().trim();
        
        // Level 2: Exact document match
        if (winningDocNames.contains(docName)) {
            return PRIORITY_DOC_MATCH;
        }
        
        // Level 1: Topic keyword overlap
        // Tokenize the image's document name and check for overlap with topic keywords
        Set<String> imageKeywords = Arrays.stream(docName.split("[\\s:,\\-_()]+"))
            .filter(w -> w.length() >= MIN_KEYWORD_LENGTH)
            .filter(w -> !STOP_WORDS.contains(w))
            .collect(Collectors.toSet());
        
        for (String keyword : imageKeywords) {
            if (topicKeywords.contains(keyword)) {
                return PRIORITY_TOPIC_MATCH;
            }
        }
        
        // Level 0: Unrelated
        return PRIORITY_UNRELATED;
    }
}
