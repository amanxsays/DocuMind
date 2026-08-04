package com.accenture.intern.docmind.aiservices.knowledge;

import com.accenture.intern.docmind.aiservices.understanding.SemanticChunkMetadata;
import com.accenture.intern.docmind.aiservices.understanding.TextEntityExtractionService;
import com.accenture.intern.docmind.entity.DocumentChunk;
import com.accenture.intern.docmind.entity.knowledge.*;
import com.accenture.intern.docmind.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.accenture.intern.docmind.repository.DocumentChunkRepository;

/**
 * Builds the Knowledge Index during ingestion.
 *
 * Called after document_chunks are saved — fire-and-forget via @Async,
 * so it never adds latency to the user-facing upload flow.
 *
 * For each chunk:
 *  1. Extract entities (deterministic, zero LLM)
 *  2. Upsert KnowledgeNode (INSERT ... ON CONFLICT)
 *  3. Insert KnowledgeOccurrence (snippet, page, sentence_index)
 *  4. Insert KnowledgeAlias (inline regex + dictionary lookup)
 *  5. Insert KnowledgeDocument (which attachment introduced this node)
 *  6. Upsert KnowledgeRelationship for all pairs in same chunk
 *  7. Link nearby media chunks via KnowledgeMedia
 *  8. Mark representative snippets
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeIndexService {

    private final KnowledgeNodeRepository     nodeRepo;
    private final KnowledgeAliasRepository    aliasRepo;
    private final KnowledgeOccurrenceRepository occurrenceRepo;
    private final KnowledgeRelationshipRepository relationshipRepo;
    private final KnowledgeMediaRepository    mediaRepo;
    private final KnowledgeDocumentRepository documentRepo;
    private final DocumentChunkRepository    chunkRepo;
    private final TextEntityExtractionService extractor;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    // Sentences are split on . ! ? followed by whitespace — simple but effective
    private static final java.util.regex.Pattern SENTENCE_SPLIT =
            java.util.regex.Pattern.compile("(?<=[.!?])\\s+");

    /**
     * Entry point — called from EmbeddingService after saveChunksForKeywordSearch() completes.
     *
     * @param savedChunks  The DocumentChunk rows just persisted (they have real IDs now)
     * @param sessionId    Current session
     * @param attachmentId The Attachment that was uploaded (null for Wikipedia)
     * @param sourceName   Display fallback name (e.g. "Neymar Jr" for Wikipedia)
     */
    /**
     * Reindex all existing document_chunks for a session from scratch.
     * Clears old knowledge nodes/occurrences/aliases/media/documents/relationships,
     * then re-runs the full indexing pipeline on every chunk.
     * Useful when the indexer was broken at upload time and data needs to be rebuilt.
     *
     * NOTE: this is intentionally NOT @Async — it is called from the REST controller
     * which handles its own async behaviour (the HTTP response is fire-and-forget).
     */
    @Transactional
    public void reindexSession(Long sessionId) {
        log.info("[KnowledgeIndex] Reindexing session={} — clearing old knowledge data first", sessionId);

        // 1. Delete all existing knowledge data for this session
        List<KnowledgeNode> existingNodes = nodeRepo.findBySessionId(sessionId);
        for (KnowledgeNode node : existingNodes) {
            UUID nodeId = node.getId();
            occurrenceRepo.deleteAll(occurrenceRepo.findByNodeIdOrderByLocalFrequencyDescPositionScoreDesc(nodeId));
            aliasRepo.deleteAll(aliasRepo.findByNodeId(nodeId));
            mediaRepo.deleteAll(mediaRepo.findByNodeId(nodeId));
            documentRepo.deleteAll(documentRepo.findByNodeId(nodeId));
            relationshipRepo.deleteAll(relationshipRepo.findTopRelationships(nodeId));
        }
        nodeRepo.deleteAll(existingNodes);
        log.info("[KnowledgeIndex] Cleared {} existing nodes for session={}", existingNodes.size(), sessionId);

        // 2. Re-fetch all chunks and reindex (inline — no @Async self-call)
        List<DocumentChunk> allChunks = chunkRepo.findBySessionIdOrderByChunkIndexAsc(sessionId);
        log.info("[KnowledgeIndex] Found {} chunks to reindex for session={}", allChunks.size(), sessionId);

        if (allChunks.isEmpty()) {
            log.warn("[KnowledgeIndex] No chunks found for session={}", sessionId);
            return;
        }

        // Group by source name and run indexing inline (not via @Async)
        Map<String, List<DocumentChunk>> bySource = allChunks.stream()
                .collect(Collectors.groupingBy(c -> c.getSourceName() != null ? c.getSourceName() : ""));

        for (Map.Entry<String, List<DocumentChunk>> entry : bySource.entrySet()) {
            List<DocumentChunk> chunks = entry.getValue();
            String sourceName = entry.getKey();

            List<DocumentChunk> textChunks  = chunks.stream().filter(c -> !isMedia(c)).toList();
            List<DocumentChunk> mediaChunks = chunks.stream().filter(this::isMedia).toList();
            Map<Integer, List<UUID>> chunkToNodes = new LinkedHashMap<>();
            Map<Integer, Map<UUID, Set<Integer>>> chunkToNodeSentences = new LinkedHashMap<>();

            for (DocumentChunk chunk : textChunks) {
                List<UUID> nodesInChunk = indexChunk(chunk, sessionId, null, sourceName, chunkToNodeSentences);
                if (chunk.getChunkIndex() != null) {
                    chunkToNodes.put(chunk.getChunkIndex(), nodesInChunk);
                }
            }
            buildRelationships(textChunks, chunkToNodes, chunkToNodeSentences);
            linkMedia(textChunks, mediaChunks, chunkToNodes);
            markRepresentativeSnippets(sessionId, chunkToNodes);
            computeImportanceScores(sessionId);
            log.info("[KnowledgeIndex] Reindexed source='{}': {} text, {} media chunks",
                     sourceName, textChunks.size(), mediaChunks.size());
        }

        log.info("[KnowledgeIndex] ✅ Reindex complete for session={}", sessionId);
    }

    // NOTE: @Async intentionally removed.
    // This method is called from a Reactor boundedElastic thread inside EmbeddingService,
    // which means Spring's @Async AOP proxy is bypassed entirely — the annotation has no effect.
    // The boundedElastic thread pool is already off the main request thread, so blocking JPA
    // calls here are safe and will not stall user-facing requests.
    public void indexDocument(List<DocumentChunk> savedChunks, Long sessionId,
                              Long attachmentId, String sourceName) {
        log.info("====================================================");
        log.info("[KnowledgeIndex] KNOWLEDGE INDEX STARTED");
        log.info("[KnowledgeIndex] Session : {}", sessionId);
        log.info("[KnowledgeIndex] Source  : {}", sourceName);
        log.info("[KnowledgeIndex] Chunks  : {}", savedChunks == null ? "NULL" : savedChunks.size());
        log.info("[KnowledgeIndex] Thread  : {}", Thread.currentThread().getName());
        log.info("====================================================");

        if (savedChunks == null || savedChunks.isEmpty()) {
            log.warn("[KnowledgeIndex] ABORTING - savedChunks is null or empty!");
            return;
        }

        try {
            List<DocumentChunk> textChunks  = savedChunks.stream().filter(c -> !isMedia(c)).toList();
            List<DocumentChunk> mediaChunks = savedChunks.stream().filter(this::isMedia).toList();
            log.info("[KnowledgeIndex] textChunks={} mediaChunks={}", textChunks.size(), mediaChunks.size());

            if (textChunks.isEmpty()) {
                log.warn("[KnowledgeIndex] ABORTING - no text chunks found (all chunks classified as media?)");
                return;
            }

            Map<Integer, List<UUID>> chunkToNodes = new LinkedHashMap<>();
            Map<Integer, Map<UUID, Set<Integer>>> chunkToNodeSentences = new LinkedHashMap<>();

            int totalNodesSaved = 0;
            for (DocumentChunk chunk : textChunks) {
                List<UUID> nodesInChunk = indexChunk(chunk, sessionId, attachmentId, sourceName, chunkToNodeSentences);
                totalNodesSaved += nodesInChunk.size();
                if (chunk.getChunkIndex() != null) {
                    chunkToNodes.put(chunk.getChunkIndex(), nodesInChunk);
                }
            }

            log.info("[KnowledgeIndex] CHECKPOINT: All {} text chunks processed. Total nodes saved = {}",
                     textChunks.size(), totalNodesSaved);

            if (totalNodesSaved == 0) {
                log.warn("[KnowledgeIndex] WARNING: zero nodes saved! Entity extractor returned nothing for ALL chunks.");
            }

            log.info("[KnowledgeIndex] Building relationships...");
            buildRelationships(textChunks, chunkToNodes, chunkToNodeSentences);

            log.info("[KnowledgeIndex] Linking media...");
            linkMedia(textChunks, mediaChunks, chunkToNodes);

            log.info("[KnowledgeIndex] Marking representative snippets...");
            markRepresentativeSnippets(sessionId, chunkToNodes);

            log.info("[KnowledgeIndex] Computing importance scores...");
            computeImportanceScores(sessionId);

            log.info("[KnowledgeIndex] ===================================================");
            log.info("[KnowledgeIndex] DONE session={} source='{}'", sessionId, sourceName);
            log.info("[KnowledgeIndex] text={} media={} totalNodes={}", textChunks.size(), mediaChunks.size(), totalNodesSaved);
            log.info("[KnowledgeIndex] ===================================================");

        } catch (Exception e) {
            log.error("[KnowledgeIndex] FAILED for session={} source='{}': {}",
                      sessionId, sourceName, e.getMessage(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Chunk-level indexing
    // -------------------------------------------------------------------------

    private List<UUID> indexChunk(DocumentChunk chunk, Long sessionId,
                                   Long attachmentId, String sourceName,
                                   Map<Integer, Map<UUID, Set<Integer>>> chunkToNodeSentences) {
        String text = chunk.getContent();
        if (text == null || text.isBlank()) return List.of();

        SemanticChunkMetadata meta = extractor.extractEntities(text);

        Set<String> allTerms = new LinkedHashSet<>();
        if (meta.entities()     != null) allTerms.addAll(meta.entities());
        if (meta.topics()       != null) allTerms.addAll(meta.topics());
        if (meta.technologies() != null) allTerms.addAll(meta.technologies());

        // Log first chunk in detail so we can see if extraction works
        if (chunk.getChunkIndex() != null && chunk.getChunkIndex() <= 1) {
            log.info("[KnowledgeIndex] SAMPLE chunk[{}] extracted {} terms: {}",
                     chunk.getChunkIndex(), allTerms.size(),
                     allTerms.stream().limit(10).collect(java.util.stream.Collectors.joining(", ")));
        }

        // Build sentence index map: term → first sentence index where it appears
        String[] sentences = SENTENCE_SPLIT.split(text);
        Map<String, Integer> termSentenceIndex = buildSentenceIndex(sentences, allTerms);

        List<UUID> nodeIds = new ArrayList<>();

        for (String term : allTerms) {
            if (term == null || term.isBlank() || term.length() < 2) continue;

            // Second-pass concept stop-word gate (safety net for topics/tech lists)
            if (EntityClassifier.isConceptStopWord(term)) continue;

            String normalizedName = AliasExtractorUtil.normalize(term);
            if (normalizedName.isBlank()) continue;

            // Classify the term and get its semantic type
            String entityType = EntityClassifier.classify(term);

            // Upsert the node with its proper type
            UUID nodeId = upsertNode(term, normalizedName, sessionId, entityType);
            nodeIds.add(nodeId);

            // Count frequency of this term in chunk text
            int freq = countOccurrences(text.toLowerCase(Locale.ENGLISH),
                                        normalizedName.toLowerCase(Locale.ENGLISH));

            // Compute position score: where in the chunk does it first appear?
            double posScore = computePositionScore(text, term);

            // Extract a snippet around the mention
            String snippet = extractSnippet(text, term, 200);

            int sentenceIdx = termSentenceIndex.getOrDefault(normalizedName, -1);
            if (chunk.getChunkIndex() != null) {
                chunkToNodeSentences.computeIfAbsent(chunk.getChunkIndex(), k -> new LinkedHashMap<>())
                                    .computeIfAbsent(nodeId, k -> new HashSet<>())
                                    .add(sentenceIdx);
            }

            // Create occurrence record
            KnowledgeOccurrence occ = KnowledgeOccurrence.builder()
                    .nodeId(nodeId)
                    .chunkId(chunk.getId())
                    .sessionId(sessionId)
                    .pageNumber(chunk.getPage())
                    .sectionPath(chunk.getSectionPath())
                    .sentenceIndex(sentenceIdx)
                    .charOffset(text.toLowerCase(Locale.ENGLISH).indexOf(normalizedName.toLowerCase(Locale.ENGLISH)))
                    .snippet(snippet)
                    .localFrequency(Math.max(1, freq))
                    .positionScore(posScore)
                    .isRepresentative(false)
                    .build();
            occurrenceRepo.save(occ);

            // Update mention count on node — use JdbcTemplate to avoid @Modifying transaction requirement
            jdbcTemplate.update(
                "UPDATE knowledge_nodes SET mention_count = mention_count + ?, updated_at = NOW() WHERE id = CAST(? AS uuid)",
                Math.max(1, freq), nodeId.toString());

            // Register aliases
            registerAliases(nodeId, term, text);

            // Register source document (once per attachment per node)
            registerDocument(nodeId, sessionId, attachmentId, sourceName);
        }

        return nodeIds;
    }

    // -------------------------------------------------------------------------
    // Node upsert
    // -------------------------------------------------------------------------

    private UUID upsertNode(String displayName, String normalizedName, Long sessionId, String type) {
        return nodeRepo.findBySessionIdAndNormalizedName(sessionId, normalizedName)
                .map(existing -> {
                    // Node already exists — update timestamp; upgrade type if we now know it
                    if ("UNKNOWN".equals(existing.getType()) && !"UNKNOWN".equals(type)) {
                        existing.setType(type);
                    }
                    existing.setUpdatedAt(LocalDateTime.now());
                    nodeRepo.save(existing);
                    return existing.getId();
                })
                .orElseGet(() -> {
                    KnowledgeNode newNode = KnowledgeNode.builder()
                            .sessionId(sessionId)
                            .displayName(displayName)
                            .normalizedName(normalizedName)
                            .type(type)   // classified type instead of always UNKNOWN
                            .mentionCount(0)
                            .documentCount(0)
                            .createdAt(LocalDateTime.now())
                            .updatedAt(LocalDateTime.now())
                            .build();
                    return nodeRepo.save(newNode).getId();
                });
    }

    // -------------------------------------------------------------------------
    // Alias registration
    // -------------------------------------------------------------------------

    private void registerAliases(UUID nodeId, String term, String chunkText) {
        // 1. Inline regex: "Full Name (ABBR)"
        Map<String, List<AliasExtractorUtil.AliasResult>> inlineAliases =
                AliasExtractorUtil.extractFromText(chunkText);
        inlineAliases.getOrDefault(term, List.of()).forEach(ar ->
                saveAlias(nodeId, ar.alias(), ar.source()));

        // 2. Dictionary lookup for the term itself
        AliasExtractorUtil.lookupDictionary(term).ifPresent(ar ->
                saveAlias(nodeId, ar.alias(), ar.source()));

        // 3. If term IS an abbreviation in the dictionary, save the expanded form as alias
        String upper = term.trim().toUpperCase(Locale.ENGLISH);
        String expanded = AliasExtractorUtil.ABBREVIATION_DICTIONARY.get(upper);
        if (expanded != null) {
            saveAlias(nodeId, expanded, "DICTIONARY");
        }
    }

    private void saveAlias(UUID nodeId, String alias, String source) {
        if (alias == null || alias.isBlank()) return;
        String normalized = AliasExtractorUtil.normalize(alias);
        if (!aliasRepo.existsByNodeIdAndNormalizedAlias(nodeId, normalized)) {
            aliasRepo.save(KnowledgeAlias.builder()
                    .nodeId(nodeId)
                    .alias(alias)
                    .normalizedAlias(normalized)
                    .confidence(1.0)
                    .source(source)
                    .build());
        }
    }

    // -------------------------------------------------------------------------
    // Source document registration
    // -------------------------------------------------------------------------

    private void registerDocument(UUID nodeId, Long sessionId, Long attachmentId, String sourceName) {
        try {
            if (attachmentId != null) {
                // For file uploads: check exact match by node+attachment
                if (documentRepo.existsByNodeIdAndAttachmentId(nodeId, attachmentId)) return;
            } else {
                // For Wikipedia (null attachmentId): check by node+session+sourceName to avoid duplicates across same doc, but allow different docs
                if (documentRepo.existsByNodeIdAndSessionIdAndSourceName(nodeId, sessionId, sourceName)) return;
            }
            KnowledgeDocument doc = KnowledgeDocument.builder()
                    .nodeId(nodeId)
                    .attachmentId(attachmentId)
                    .sessionId(sessionId)
                    .sourceName(sourceName)
                    .build();
            documentRepo.save(doc);
            // Use JdbcTemplate to avoid @Modifying transaction requirement
            jdbcTemplate.update(
                "UPDATE knowledge_nodes SET document_count = document_count + 1, updated_at = NOW() WHERE id = CAST(? AS uuid)",
                nodeId.toString());
        } catch (Exception e) {
            // Ignore duplicate constraint violations — expected on concurrent ingestion
        }
    }

    // -------------------------------------------------------------------------
    // Relationship building
    // -------------------------------------------------------------------------

    private void buildRelationships(List<DocumentChunk> chunks,
                                    Map<Integer, List<UUID>> chunkToNodes,
                                    Map<Integer, Map<UUID, Set<Integer>>> chunkToNodeSentences) {
        String sql = "INSERT INTO knowledge_relationships (id, source_node_id, target_node_id, co_occurrence_count, same_sentence_count, same_section_count) " +
                     "VALUES (gen_random_uuid(), ?, ?, 1, ?, ?) " +
                     "ON CONFLICT (source_node_id, target_node_id) DO UPDATE " +
                     "SET co_occurrence_count = knowledge_relationships.co_occurrence_count + 1, " +
                     "    same_sentence_count = knowledge_relationships.same_sentence_count + EXCLUDED.same_sentence_count, " +
                     "    same_section_count  = knowledge_relationships.same_section_count  + EXCLUDED.same_section_count";

        List<Object[]> batchArgs = new ArrayList<>();

        for (DocumentChunk chunk : chunks) {
            if (chunk.getChunkIndex() == null) continue;
            List<UUID> nodesInChunk = chunkToNodes.getOrDefault(chunk.getChunkIndex(), List.of());
            if (nodesInChunk.size() < 2) continue;

            Map<UUID, Set<Integer>> nodeSentences = chunkToNodeSentences.getOrDefault(chunk.getChunkIndex(), Collections.emptyMap());

            // For each unique pair in this chunk
            for (int i = 0; i < nodesInChunk.size(); i++) {
                for (int j = i + 1; j < nodesInChunk.size(); j++) {
                    UUID a = nodesInChunk.get(i);
                    UUID b = nodesInChunk.get(j);

                    Set<Integer> aSents = nodeSentences.getOrDefault(a, Collections.emptySet());
                    Set<Integer> bSents = nodeSentences.getOrDefault(b, Collections.emptySet());
                    boolean shares = false;
                    for (Integer s : aSents) {
                        if (s != -1 && bSents.contains(s)) {
                            shares = true;
                            break;
                        }
                    }

                    int sameSentence = shares ? 1 : 0;
                    int sameSection  = 1; // same chunk → same section by definition

                    batchArgs.add(new Object[]{a, b, sameSentence, sameSection});
                    batchArgs.add(new Object[]{b, a, sameSentence, sameSection});
                }
            }
        }
        
        if (!batchArgs.isEmpty()) {
            // Process in batches of 500 to avoid PostgreSQL parameter limits on large documents
            int batchSize = 500;
            for (int i = 0; i < batchArgs.size(); i += batchSize) {
                List<Object[]> batch = batchArgs.subList(i, Math.min(i + batchSize, batchArgs.size()));
                try {
                    jdbcTemplate.batchUpdate(sql, batch);
                } catch (Exception e) {
                    log.warn("[KnowledgeIndex] Relationship batch {} failed (likely duplicate): {}", i / batchSize, e.getMessage());
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Media linking
    // -------------------------------------------------------------------------

    private void linkMedia(List<DocumentChunk> textChunks, List<DocumentChunk> mediaChunks,
                           Map<Integer, List<UUID>> chunkToNodes) {
        if (mediaChunks.isEmpty()) return;

        for (DocumentChunk mediaChunk : mediaChunks) {
            if (mediaChunk.getChunkIndex() == null) continue;
            int mediaIdx = mediaChunk.getChunkIndex();

            // Gather nodes from text chunks within ±2 positions
            Set<UUID> nearbyNodes = new LinkedHashSet<>();
            for (int offset = -2; offset <= 2; offset++) {
                List<UUID> nodes = chunkToNodes.get(mediaIdx + offset);
                if (nodes != null) nearbyNodes.addAll(nodes);
            }

            for (UUID nodeId : nearbyNodes) {
                if (!mediaRepo.existsByNodeIdAndMediaChunkId(nodeId, mediaChunk.getId())) {
                    mediaRepo.save(KnowledgeMedia.builder()
                            .nodeId(nodeId)
                            .mediaChunkId(mediaChunk.getId())
                            .build());
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Representative snippet selection
    // -------------------------------------------------------------------------

    private void markRepresentativeSnippets(Long sessionId, Map<Integer, List<UUID>> chunkToNodes) {
        Set<UUID> allNodes = chunkToNodes.values().stream()
                .flatMap(Collection::stream)
                .collect(Collectors.toSet());

        for (UUID nodeId : allNodes) {
            try {
                // Use JdbcTemplate for @Modifying queries to avoid transaction requirement
                jdbcTemplate.update(
                    "UPDATE knowledge_occurrences SET is_representative = FALSE WHERE node_id = CAST(? AS uuid) AND session_id = ?",
                    nodeId.toString(), sessionId);
                String bestId = occurrenceRepo.findBestOccurrenceId(nodeId, sessionId);
                if (bestId != null) {
                    jdbcTemplate.update(
                        "UPDATE knowledge_occurrences SET is_representative = TRUE WHERE id = CAST(? AS uuid)",
                        bestId);
                }
            } catch (Exception e) {
                log.warn("[KnowledgeIndex] Failed to mark representative for node {}: {}", nodeId, e.getMessage());
            }
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private boolean isMedia(DocumentChunk chunk) {
        String mt = chunk.getMediaType();
        String st = chunk.getSourceType();
        return "IMAGE".equalsIgnoreCase(mt) || "VIDEO".equalsIgnoreCase(mt) || "AUDIO".equalsIgnoreCase(mt)
            || "IMAGE".equalsIgnoreCase(st) || "PDF_IMAGE".equalsIgnoreCase(st)
            || (chunk.getMediaUrl() != null && !chunk.getMediaUrl().isBlank());
    }

    private int countOccurrences(String text, String term) {
        if (term == null || term.isBlank()) return 1;
        int count = 0, idx = 0;
        while ((idx = text.indexOf(term, idx)) != -1) { count++; idx += term.length(); }
        return Math.max(1, count);
    }

    private double computePositionScore(String text, String term) {
        if (text == null || text.isBlank() || term == null) return 0.5;
        int idx = text.toLowerCase(Locale.ENGLISH).indexOf(term.toLowerCase(Locale.ENGLISH));
        if (idx < 0) return 0.5;
        return 1.0 - ((double) idx / Math.max(1, text.length()));
    }

    private String extractSnippet(String text, String term, int windowSize) {
        if (text == null || term == null) return "";
        int idx = text.toLowerCase(Locale.ENGLISH).indexOf(term.toLowerCase(Locale.ENGLISH));
        if (idx < 0) return text.substring(0, Math.min(windowSize, text.length()));
        int start = Math.max(0, idx - windowSize / 2);
        int end   = Math.min(text.length(), idx + term.length() + windowSize / 2);
        String raw = text.substring(start, end).trim();
        return (start > 0 ? "..." : "") + raw + (end < text.length() ? "..." : "");
    }

    private Map<String, Integer> buildSentenceIndex(String[] sentences, Set<String> terms) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < sentences.length; i++) {
            String sl = sentences[i].toLowerCase(Locale.ENGLISH);
            for (String term : terms) {
                String nt = AliasExtractorUtil.normalize(term);
                if (!result.containsKey(nt) && sl.contains(nt)) {
                    result.put(nt, i);
                }
            }
        }
        return result;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Importance Score Computation
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Computes and persists importanceScore for every KnowledgeNode in this session.
     *
     * Formula (all inputs log-normalized to handle outliers):
     *   importance = 0.35 × norm(mentionCount)
     *              + 0.30 × norm(documentCount)
     *              + 0.20 × norm(relationshipDegree)
     *              + 0.15 × typeWeight
     *
     * norm(x) = log(x+1) / log(maxX+1)   — yields [0,1] relative to session max
     *
     * Runs once per ingestion batch, after all chunks are indexed.
     * Uses JdbcTemplate to avoid @Modifying transaction requirements.
     */
    private void computeImportanceScores(Long sessionId) {
        try {
            List<com.accenture.intern.docmind.entity.knowledge.KnowledgeNode> nodes =
                    nodeRepo.findBySessionId(sessionId);
            if (nodes.isEmpty()) return;

            // Step 1: compute raw relationship degree for each node
            Map<UUID, Integer> relDegree = new HashMap<>();
            for (com.accenture.intern.docmind.entity.knowledge.KnowledgeNode node : nodes) {
                try {
                    Integer degree = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM knowledge_relationships WHERE source_node_id = CAST(? AS uuid)",
                        Integer.class, node.getId().toString());
                    relDegree.put(node.getId(), degree != null ? degree : 0);
                } catch (Exception e) {
                    relDegree.put(node.getId(), 0);
                }
            }

            // Step 2: find session maxima for normalization
            double maxMention = nodes.stream().mapToInt(n -> n.getMentionCount()).max().orElse(1);
            double maxDoc     = nodes.stream().mapToInt(n -> n.getDocumentCount()).max().orElse(1);
            double maxRel     = relDegree.values().stream().mapToInt(i -> i).max().orElse(1);

            double logMaxMention = Math.log(maxMention + 1);
            double logMaxDoc     = Math.log(maxDoc + 1);
            double logMaxRel     = Math.log(maxRel + 1);

            // Step 3: compute score and batch-update
            List<Object[]> batchArgs = new ArrayList<>();
            for (com.accenture.intern.docmind.entity.knowledge.KnowledgeNode node : nodes) {
                double normMention = logMaxMention > 0
                        ? Math.log(node.getMentionCount() + 1) / logMaxMention : 0;
                double normDoc     = logMaxDoc > 0
                        ? Math.log(node.getDocumentCount() + 1) / logMaxDoc : 0;
                double normRel     = logMaxRel > 0
                        ? Math.log(relDegree.getOrDefault(node.getId(), 0) + 1) / logMaxRel : 0;
                double tw          = EntityClassifier.typeWeight(node.getType());

                double score = 0.35 * normMention
                             + 0.30 * normDoc
                             + 0.20 * normRel
                             + 0.15 * tw;
                score = Math.min(1.0, Math.max(0.0, score)); // clamp to [0,1]
                batchArgs.add(new Object[]{ score, node.getId() });
            }

            jdbcTemplate.batchUpdate(
                "UPDATE knowledge_nodes SET importance_score = ? WHERE id = ?",
                batchArgs);

            long highlighted = batchArgs.stream()
                    .filter(a -> (double) a[0] >= 0.35).count();
            log.info("[KnowledgeIndex] Importance scores computed: {} nodes, {} above highlight threshold (≥0.35)",
                     nodes.size(), highlighted);

        } catch (Exception e) {
            log.warn("[KnowledgeIndex] Failed to compute importance scores: {}", e.getMessage());
        }
    }
}
