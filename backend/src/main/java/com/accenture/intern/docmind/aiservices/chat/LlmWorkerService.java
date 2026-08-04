package com.accenture.intern.docmind.aiservices.chat;

import com.accenture.intern.docmind.aiservices.context.ContextBuilderService;
import com.accenture.intern.docmind.aiservices.context.CitationService;
import com.accenture.intern.docmind.aiservices.retrieval.MessagesPineconeVectorStore;
import com.accenture.intern.docmind.aiservices.memory.MemoryGatingService;
import com.accenture.intern.docmind.dto.chat.ChatJob;
import com.accenture.intern.docmind.dto.chat.ContextResult;
import com.accenture.intern.docmind.dto.chat.SessionUploadState;
import com.accenture.intern.docmind.dto.chat.UploadState;
import com.accenture.intern.docmind.dto.context.DocumentReference;
import com.accenture.intern.docmind.dto.context.SessionContext;
import com.accenture.intern.docmind.entity.Message;
import com.accenture.intern.docmind.entity.MessageStatus;
import com.accenture.intern.docmind.entity.Session;
import com.accenture.intern.docmind.aiservices.model.ModelFactory;
import com.accenture.intern.docmind.repository.MessageRepository;
import com.accenture.intern.docmind.repository.SessionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.data.redis.connection.stream.*;

import jakarta.annotation.PostConstruct;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Slf4j
@Service
public class LlmWorkerService {

    private final ChatClient chatClient;
    private final ContextBuilderService contextBuilderService;
    private final CitationService citationService;
    private final MessageRepository messageRepository;
    private final SessionRepository sessionRepository;
    private final ObjectMapper objectMapper;
    private final ModelFactory modelFactory;
    private final MessagesPineconeVectorStore messagesVectorStore;
    private final MemoryGatingService memoryGatingService;
    private final com.accenture.intern.docmind.aiservices.memory.TopicShiftDetectorService topicShiftDetectorService;
    private final com.accenture.intern.docmind.service.SessionCacheService sessionCacheService;
    private final RedisTemplate<String, Object> redisTemplate;
    private final org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate;

    private StreamOperations<String, Object, Object> streamOps;
    private static final String CONSUMER_GROUP = "llm-workers";
    private final String consumerName = "llm-worker-1";
    private static final String STREAM_KEY = "chat_jobs";
    private volatile boolean running = true;
    private final java.util.concurrent.ExecutorService workerExecutor;
    private final com.accenture.intern.docmind.service.AnalyticsService analyticsService;
    private final TransactionTemplate transactionTemplate;
    private final ChatGenerationManager chatGenerationManager;
    private final com.accenture.intern.docmind.aiservices.retrieval.AttributionService attributionService;

    private final com.accenture.intern.docmind.aiservices.context.SuggestedQuestionsService suggestedQuestionsService;
    private final QueryPreprocessor queryPreprocessor;
    private final com.accenture.intern.docmind.aiservices.retrieval.HybridRetrievalService hybridRetrievalService;
    private final com.accenture.intern.docmind.repository.KnowledgeNodeRepository knowledgeNodeRepository;

    public LlmWorkerService(ChatClient.Builder chatClientBuilder,
            ContextBuilderService contextBuilderService,
            CitationService citationService,
            MessageRepository messageRepository,
            SessionRepository sessionRepository,
            ObjectMapper objectMapper,
            ModelFactory modelFactory,
            MessagesPineconeVectorStore messagesVectorStore,
            MemoryGatingService memoryGatingService,
            com.accenture.intern.docmind.aiservices.memory.TopicShiftDetectorService topicShiftDetectorService,
            com.accenture.intern.docmind.service.SessionCacheService sessionCacheService,
            com.accenture.intern.docmind.aiservices.context.SuggestedQuestionsService suggestedQuestionsService,
            RedisTemplate<String, Object> redisTemplate,
            org.springframework.data.redis.core.StringRedisTemplate stringRedisTemplate,
            java.util.concurrent.ExecutorService workerExecutor,
            com.accenture.intern.docmind.service.AnalyticsService analyticsService,
            TransactionTemplate transactionTemplate,
            ChatGenerationManager chatGenerationManager,
            QueryPreprocessor queryPreprocessor,
            com.accenture.intern.docmind.aiservices.retrieval.AttributionService attributionService,
            com.accenture.intern.docmind.aiservices.retrieval.HybridRetrievalService hybridRetrievalService,
            com.accenture.intern.docmind.repository.KnowledgeNodeRepository knowledgeNodeRepository) {
        this.chatClient = chatClientBuilder.build();
        this.contextBuilderService = contextBuilderService;
        this.hybridRetrievalService = hybridRetrievalService;
        this.knowledgeNodeRepository = knowledgeNodeRepository;
        this.queryPreprocessor = queryPreprocessor;
        this.citationService = citationService;
        this.messageRepository = messageRepository;
        this.sessionRepository = sessionRepository;
        this.objectMapper = objectMapper;
        this.modelFactory = modelFactory;
        this.messagesVectorStore = messagesVectorStore;
        this.memoryGatingService = memoryGatingService;
        this.topicShiftDetectorService = topicShiftDetectorService;
        this.sessionCacheService = sessionCacheService;
        this.suggestedQuestionsService = suggestedQuestionsService;
        this.redisTemplate = redisTemplate;
        this.stringRedisTemplate = stringRedisTemplate;
        this.workerExecutor = workerExecutor;
        this.analyticsService = analyticsService;
        this.transactionTemplate = transactionTemplate;
        this.chatGenerationManager = chatGenerationManager;
        this.attributionService = attributionService;
        this.streamOps = this.redisTemplate.opsForStream();
    }

    @PostConstruct
    public void init() {
        streamOps = redisTemplate.opsForStream();
        try {
            streamOps.createGroup(STREAM_KEY, ReadOffset.from("0"), CONSUMER_GROUP);
        } catch (Exception e) {
            log.info("Consumer group likely exists already");
        }
        workerExecutor.submit(this::runWorker);
    }

    @jakarta.annotation.PreDestroy
    public void destroy() {
        running = false;
    }

    public void runWorker() {
        log.info("LlmWorkerService started polling for jobs...");
        while (running) {
            try {
                List<MapRecord<String, Object, Object>> records = streamOps.read(
                        Consumer.from(CONSUMER_GROUP, consumerName),
                        StreamReadOptions.empty().block(Duration.ofSeconds(30)).count(1),
                        StreamOffset.create(STREAM_KEY, ReadOffset.lastConsumed()));

                if (records != null && !records.isEmpty()) {
                    for (MapRecord<String, Object, Object> record : records) {
                        processJob(record);
                    }
                } else {
                    // Try PEL (Pending Entries List) if no new messages
                    records = streamOps.read(
                            Consumer.from(CONSUMER_GROUP, consumerName),
                            StreamReadOptions.empty().count(10),
                            StreamOffset.create(STREAM_KEY, ReadOffset.from("0")));
                    if (records != null && !records.isEmpty()) {
                        for (MapRecord<String, Object, Object> record : records) {
                            log.info("Recovered job from PEL: {}", record.getId());
                            processJob(record);
                        }
                    }
                }
            } catch (Exception e) {
                if (e.getMessage() != null && e.getMessage().contains("NOGROUP")) {
                    try {
                        streamOps.createGroup(STREAM_KEY, ReadOffset.from("0"), CONSUMER_GROUP);
                    } catch (Exception ignored) {
                    }
                    try {
                        Thread.sleep(1000); // Backoff slightly to avoid tight loop
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                } else {
                    log.error("Error polling jobs from Redis stream", e);
                    try {
                        Thread.sleep(5000); // Backoff on error
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
    }

    private void processJob(MapRecord<String, Object, Object> record) {
        Map<Object, Object> value = record.getValue();
        Long messageId = Long.parseLong((String) value.get("messageId"));
        log.info("LlmWorkerService picked up job for messageId: {}", messageId);

        Long sessionId = Long.parseLong((String) value.get("sessionId"));
        String query = (String) value.get("query");
        String model = (String) value.get("model");
        String inflightJobIdsStr = (String) value.get("inflightJobIds");
        List<String> inflightJobIds = new java.util.ArrayList<>();
        if (inflightJobIdsStr != null && !inflightJobIdsStr.isEmpty()) {
            try {
                inflightJobIds = objectMapper.readValue(inflightJobIdsStr,
                        new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
                        });
            } catch (Exception e) {
                log.error("Failed to deserialize inflightJobIds", e);
            }
        }

        String lockKey = "lock:" + messageId;
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, "1", 5, TimeUnit.MINUTES);
        if (Boolean.FALSE.equals(acquired)) {
            log.info("Job {} already being processed", messageId);
            return;
        }

        // Set active generation state
        String stateKey = "generation-state:" + messageId;
        Map<String, String> stateMap = new HashMap<>();
        stateMap.put("sessionId", sessionId.toString());
        stateMap.put("messageId", messageId.toString());
        stateMap.put("status", "RUNNING");
        stateMap.put("startedAt", String.valueOf(System.currentTimeMillis()));
        redisTemplate.opsForHash().putAll(stateKey, stateMap);
        redisTemplate.expire(stateKey, 30, TimeUnit.MINUTES);

        // Point the session to the active generation
        String sessionActiveKey = "active-generation:" + sessionId;
        redisTemplate.opsForValue().set(sessionActiveKey, messageId.toString(), 30, TimeUnit.MINUTES);

        if (!inflightJobIds.isEmpty()) {
            updateMessageStatus(messageId, MessageStatus.WAITING_FOR_DOCUMENTS);
            long startTimeWait = System.currentTimeMillis();
            long waitTimeMs = 200;
            boolean allDone = false;

            while (System.currentTimeMillis() - startTimeWait < 120000) {
                boolean anyStillProcessing = false;
                int remaining = 0;
                for (String jId : inflightJobIds) {
                    try {
                        Long jobId = Long.parseLong(jId);
                        SessionUploadState state = sessionCacheService.getState(sessionId);
                        if (state != null) {
                            SessionUploadState.DocumentPreparationStatus docStatus = state.getDocumentStatuses()
                                    .stream()
                                    .filter(s -> s.jobId().equals(jobId))
                                    .findFirst()
                                    .orElse(null);
                            UploadState uState = docStatus != null ? docStatus.state() : null;
                            if (uState == null || uState == UploadState.QUEUED || uState == UploadState.INGESTING) {
                                anyStillProcessing = true;
                                remaining++;
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }

                if (!anyStillProcessing) {
                    allDone = true;
                    break;
                }

                try {
                    java.util.List<java.util.Map<String, String>> docsList = new java.util.ArrayList<>();
                    SessionUploadState state = sessionCacheService.getState(sessionId);
                    if (state != null) {
                        for (SessionUploadState.DocumentPreparationStatus s : state.getDocumentStatuses()) {
                            java.util.Map<String, String> map = new java.util.HashMap<>();
                            map.put("jobId", s.jobId().toString());
                            map.put("filename", s.filename());
                            map.put("state", s.state().name());
                            docsList.add(map);
                        }
                    }
                    String docsJson = new ObjectMapper().writeValueAsString(docsList);
                    publishToken(messageId, "WAITING_FOR_DOCUMENTS",
                            "{\"remaining\":" + remaining + ", \"statuses\":" + docsJson + "}");
                } catch (Exception e) {
                    log.error("Failed to serialize document statuses", e);
                    publishToken(messageId, "WAITING_FOR_DOCUMENTS", "{\"remaining\":" + remaining + "}");
                }

                try {
                    Thread.sleep(waitTimeMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                waitTimeMs = Math.min(2000, waitTimeMs * 2);
            }

            if (!allDone) {
                updateMessageStatus(messageId, MessageStatus.FAILED_TIMEOUT);
                publishToken(messageId, "error",
                        "Your documents are still being prepared. Please try again in a moment.");
                publishToken(messageId, "done", ""); // End stream
                redisTemplate.opsForHash().put(stateKey, "status", "FAILED");
                redisTemplate.delete(sessionActiveKey);
                streamOps.acknowledge(STREAM_KEY, CONSUMER_GROUP, record.getId());
                return;
            }
        }

        updateMessageStatus(messageId, MessageStatus.PROCESSING);

        try {
            transactionTemplate.executeWithoutResult(status -> {
                long startTime = System.currentTimeMillis();
                executeLlmGeneration(messageId, sessionId, query, model);
                long duration = System.currentTimeMillis() - startTime;

                analyticsService.incrementChatRequests();
                Message msg = messageRepository.findById(messageId).orElse(null);
                long tokens = (msg != null && msg.getContent() != null) ? msg.getContent().length() / 4 : 0;
                analyticsService.recordLlmGeneration(tokens, duration);
            });

            redisTemplate.opsForHash().put(stateKey, "status", "COMPLETED");
            redisTemplate.delete(sessionActiveKey);
        } catch (Exception e) {
            GenerationCancelledException cancelledEx = extractCancelledException(e);
            if (cancelledEx != null) {
                log.info("Job {} was cancelled. Saving partial content.", messageId);
                messageRepository.findById(messageId).ifPresent(msg -> {
                    String partial = cancelledEx.getPartialContent();
                    msg.setContent((partial == null || partial.trim().isEmpty()) ? "Generation stopped." : partial);
                    msg.setStatus(MessageStatus.CANCELLED);
                    messageRepository.save(msg);
                });

                publishToken(messageId, "cancelled", "");
                publishToken(messageId, "done", ""); // End stream

                redisTemplate.opsForHash().put(stateKey, "status", "CANCELLED");
                redisTemplate.delete(sessionActiveKey);
            } else {
                log.error("Failed to process job {}", messageId, e);
                updateMessageStatus(messageId, MessageStatus.FAILED);
                publishToken(messageId, "error", "Generation failed: " + e.getMessage());
                publishToken(messageId, "done", ""); // End stream

                redisTemplate.opsForHash().put(stateKey, "status", "FAILED");
                redisTemplate.delete(sessionActiveKey);
            }
        } finally {
            streamOps.acknowledge(STREAM_KEY, CONSUMER_GROUP, record.getId());
        }
    }

    private void executeLlmGeneration(Long messageId, Long sessionId, String query, String model) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found"));

        ChatGenerationManager.ChatSession chatSession = new ChatGenerationManager.ChatSession(Thread.currentThread());
        chatGenerationManager.register(messageId, chatSession);

        try {

            // Topic Shift Detection (Memory Architecture Layer 3/4)
            boolean topicShifted = topicShiftDetectorService.detectTopicShift(sessionId, query);

            SessionUploadState state = sessionCacheService.getState(sessionId);

            int waitSeconds = 0;
            while (state != null && state.getPendingIngestionsCount() > 0 && waitSeconds < 120) {
                log.info(
                        "Session {} has {} pending ingestions, waiting for them to complete before generating response...",
                        sessionId, state.getPendingIngestionsCount());
                try {
                    String statusPayload = objectMapper.writeValueAsString(state.getDocumentStatuses());
                    publishToken(messageId, "ingestion_status", statusPayload);
                } catch (Exception e) {
                    log.error("Failed to serialize ingestion status", e);
                }
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new GenerationCancelledException("");
                }
                if (chatSession.cancelled.get()) {
                    throw new GenerationCancelledException("");
                }
                state = sessionCacheService.getState(sessionId);
                waitSeconds++;
            }

            boolean stillIndexing = state != null && state.getPendingIngestionsCount() > 0;
            List<DocumentReference> uploadedDocs;
            if (state != null && state.getActiveDocumentNames() != null) {
                uploadedDocs = state.getActiveDocumentNames().stream()
                        .map(name -> new DocumentReference(name, System.currentTimeMillis())).toList();
            } else {
                uploadedDocs = session.getAttachments().stream()
                        .filter(a -> a.getType() != com.accenture.intern.docmind.entity.AttachmentType.IMAGE)
                        .map(a -> new DocumentReference(a.getFileName(), System.currentTimeMillis())).toList();
            }
            String activeDoc = uploadedDocs.isEmpty() ? null : uploadedDocs.get(0).filename();
            SessionContext sessionContext = new SessionContext(sessionId, uploadedDocs, activeDoc,
                    state != null ? state.getAliases() : Map.of());

            // We block here since we are in a worker thread.
            reactor.core.publisher.Sinks.Many<org.springframework.http.codec.ServerSentEvent<String>> progressSink = reactor.core.publisher.Sinks
                    .many().unicast().onBackpressureBuffer();

            progressSink.asFlux().subscribe(sse -> {
                try {
                    publishToken(messageId, sse.event(), sse.data());
                } catch (Exception ignored) {
                }
            });

            if (chatSession.cancelled.get() || Thread.currentThread().isInterrupted()) {
                throw new GenerationCancelledException("");
            }
            PreprocessedQuery preprocessedQuery = queryPreprocessor.process(query);
            ContextResult contextResult = contextBuilderService.buildContext(preprocessedQuery.getRetrievalQuery(),
                    sessionId, sessionContext, stillIndexing, progressSink).block();

            // --- Phase 2: Importance-scored Concept Extraction ---
            // Score = typeWeight(entityType) × rankBonus × log(freq+1)
            // This ensures PERSON/LOCATION/ORG in top-ranked chunks score far higher
            // than generic capitalized words like "Movie", "Directed", "Screenplay".
            Map<String, double[]> conceptScores = new LinkedHashMap<>(); // term → [score, freq]
            int chunkRank = 0;
            if (contextResult.documents() != null) {
                for (com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate cand : contextResult.documents()) {
                    chunkRank++;
                    // Rank bonus: top chunk = 1.0, drops by 0.05 per rank, min 0.2
                    double rankBonus = Math.max(0.2, 1.0 - (chunkRank - 1) * 0.05);

                    if (cand.chunk() != null && cand.chunk().getMetadata() != null) {
                        List<String> combined = new java.util.ArrayList<>();
                        // entities and topics only — skip objects (too generic)
                        String[] keys = { "entities", "topics" };
                        for (String key : keys) {
                            Object obj = cand.chunk().getMetadata().get(key);
                            if (obj instanceof java.util.Collection) {
                                combined.addAll((java.util.Collection<String>) obj);
                            } else if (obj instanceof String[]) {
                                combined.addAll(java.util.Arrays.asList((String[]) obj));
                            }
                        }
                        for (String c : combined) {
                            if (c == null || c.trim().isEmpty())
                                continue;
                            String term = c.trim();
                            // Filter out concept stop words immediately
                            if (com.accenture.intern.docmind.aiservices.knowledge.EntityClassifier
                                    .isConceptStopWord(term))
                                continue;
                            String entityType = com.accenture.intern.docmind.aiservices.knowledge.EntityClassifier
                                    .classify(term);
                            double typeWeight = com.accenture.intern.docmind.aiservices.knowledge.EntityClassifier
                                    .typeWeight(entityType);
                            // No hard gate here — importanceScore from knowledge_nodes is the real filter.
                            // typeWeight is just one input to the composite score.
                            double[] existing = conceptScores.getOrDefault(term, new double[] { 0.0, 0.0 });
                            double freq = existing[1] + 1;
                            double score = typeWeight * rankBonus * Math.log(freq + 1) + existing[0];
                            conceptScores.put(term, new double[] { score, freq });
                        }
                    }
                }
            }

            // Enrich scores with pre-computed importanceScore from knowledge_nodes where
            // available.
            // This makes the highlight decision document-driven (statistics) not
            // developer-driven (dictionaries).
            Map<String, Double> knowledgeScores = new HashMap<>();
            try {
                List<String> normalizedTerms = conceptScores.keySet().stream()
                        .map(t -> t.toLowerCase(Locale.ENGLISH).trim())
                        .toList();
                List<com.accenture.intern.docmind.entity.knowledge.KnowledgeNode> knownNodes = knowledgeNodeRepository
                        .findBySessionId(sessionId);
                for (com.accenture.intern.docmind.entity.knowledge.KnowledgeNode node : knownNodes) {
                    if (node.getImportanceScore() != null) {
                        knowledgeScores.put(node.getNormalizedName(), node.getImportanceScore());
                    }
                }
            } catch (Exception e) {
                log.warn("Could not load knowledge scores: {}", e.getMessage());
            }

            // Merge: if node exists in knowledge index, use its pre-computed score;
            // otherwise keep the retrieval-time score as fallback.
            // Threshold: importance >= 0.35 to be highlighted.
            final double HIGHLIGHT_THRESHOLD = 0.35;
            List<String> allConcepts = conceptScores.entrySet().stream()
                    .map(e -> {
                        String normalized = e.getKey().toLowerCase(Locale.ENGLISH).trim();
                        double finalScore = knowledgeScores.getOrDefault(normalized, e.getValue()[0]);
                        return new Object[] { e.getKey(), finalScore };
                    })
                    .filter(pair -> (double) pair[1] >= HIGHLIGHT_THRESHOLD)
                    .sorted((a, b) -> Double.compare((double) b[1], (double) a[1]))
                    .limit(40)
                    .map(pair -> (String) pair[0])
                    .collect(java.util.stream.Collectors.toList());

            // ── Fallback ─────────────────────────────────────────────────────────────
            // If allConcepts is empty it means EITHER:
            //   (a) importanceScore is NULL for all nodes (column was just added, scores
            //       not yet computed for this session), OR
            //   (b) entities/topics weren't stored in Pinecone chunk metadata.
            // In either case, fall back to knowledge_nodes sorted by mentionCount as a
            // proxy for importance.  This is always available once indexing completes.
            if (allConcepts.isEmpty()) {
                log.debug("[Concepts] Primary scoring empty — falling back to knowledge_nodes for session {}", sessionId);
                allConcepts = knowledgeNodeRepository.findBySessionId(sessionId).stream()
                        .sorted((a, b) -> {
                            // Prefer pre-computed importance score if available
                            if (a.getImportanceScore() != null && b.getImportanceScore() != null)
                                return Double.compare(b.getImportanceScore(), a.getImportanceScore());
                            // Otherwise use mentionCount as a proxy
                            return Integer.compare(b.getMentionCount(), a.getMentionCount());
                        })
                        .limit(40)
                        .map(n -> n.getDisplayName())
                        .collect(java.util.stream.Collectors.toList());
            }

            // Top 3 by score used for media retrieval
            List<String> topConcepts = allConcepts.stream().limit(3).toList();

            String conceptsJson = null;
            try {
                conceptsJson = objectMapper.writeValueAsString(allConcepts);
                log.info("[Concepts] Publishing {} concepts for session {}: {}",
                         allConcepts.size(), sessionId,
                         allConcepts.stream().limit(8).collect(java.util.stream.Collectors.joining(", ")));
                publishToken(messageId, "concepts", conceptsJson);
            } catch (Exception ignored) {
            }

            List<com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate> candidateMedia = new java.util.ArrayList<>();
            List<com.accenture.intern.docmind.dto.chat.VisualEvidence> finalVisuals = new java.util.ArrayList<>();
            if (contextResult.visuals() != null) {
                finalVisuals.addAll(contextResult.visuals());
            }

            List<String> targetDocs = sessionContext.uploadedDocuments() != null
                    ? sessionContext.uploadedDocuments().stream().map(DocumentReference::filename).toList()
                    : java.util.Collections.emptyList();

            java.util.Set<String> seenMediaUrls = new java.util.HashSet<>();
            for (String concept : topConcepts) {
                List<com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate> imgs = hybridRetrievalService
                        .retrieveMediaForConcept(concept, sessionId, targetDocs, 2).block();
                if (imgs != null) {
                    for (com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate cand : imgs) {
                        String url = (String) cand.chunk().getMetadata().get("mediaUrl");
                        if (url == null) url = (String) cand.chunk().getMetadata().get("imageUrl");
                        
                        if (url != null && !seenMediaUrls.contains(url)) {
                            seenMediaUrls.add(url);
                            candidateMedia.add(cand);
                        }
                    }
                }
            }

            String candidateMediaPrompt = "";
            if (!candidateMedia.isEmpty()) {
                StringBuilder mediaPrompt = new StringBuilder("\n\n[Available Candidate Media]:\n");
                int mediaIndex = finalVisuals.size() + 1;
                for (com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate cand : candidateMedia) {
                    String caption = (String) cand.chunk().getMetadata().get("caption");
                    if (caption == null)
                        caption = (String) cand.chunk().getMetadata().get("altText");
                    String url = (String) cand.chunk().getMetadata().get("mediaUrl");
                    if (url == null)
                        url = (String) cand.chunk().getMetadata().get("imageUrl"); // fallback
                    String thumb = (String) cand.chunk().getMetadata().get("thumbnailUrl");

                    String mediaId = String.format("MEDIA_%02d", mediaIndex++);

                    mediaPrompt.append("- Media ID: [").append(mediaId).append("]\n  Media URL: ").append(url)
                            .append("\n  Caption/Description: ").append(caption != null ? caption : "N/A").append("\n");

                    finalVisuals.add(new com.accenture.intern.docmind.dto.chat.VisualEvidence(
                            cand.chunk().getId(),
                            mediaId,
                            url,
                            thumb,
                            caption,
                            null,
                            null,
                            cand.finalScore(),
                            (String) cand.chunk().getMetadata().get("sourceName"),
                            (String) cand.chunk().getMetadata().get("sectionPath"),
                            cand.chunk().getMetadata().containsKey("page")
                                    ? Integer.parseInt(cand.chunk().getMetadata().get("page").toString())
                                    : null,
                            null,
                            "Concept Search Match",
                            (String) cand.chunk().getMetadata().get("type")));
                }
                candidateMediaPrompt = mediaPrompt.toString();
            }

            String finalUserPrompt = contextResult.prompt() + candidateMediaPrompt;
            if (preprocessedQuery.isTranslated()) {
                finalUserPrompt = finalUserPrompt.replace(preprocessedQuery.getRetrievalQuery(),
                        preprocessedQuery.getOriginalQuery());
            }
            org.springframework.ai.google.genai.GoogleGenAiChatOptions options = modelFactory
                    .getChatOptions(session.getUser(), model);
            String finalSystemPrompt = modelFactory.injectResponseStyle(session.getUser(),
                    contextResult.systemPrompt());

            List<Map<String, Object>> citations = citationService.extractCitations(contextResult.documents());
            String citationsJson = null;
            try {
                citationsJson = objectMapper.writeValueAsString(citations);
                publishToken(messageId, "citations", citationsJson);
            } catch (Exception ignored) {
            }

            String visualsJson = null;
            if (finalVisuals != null && !finalVisuals.isEmpty()) {
                try {
                    visualsJson = objectMapper.writeValueAsString(finalVisuals);
                    publishToken(messageId, "visuals", visualsJson);
                } catch (Exception ignored) {
                }
            }

            String fullResponse = streamAnswer(messageId, finalSystemPrompt, finalUserPrompt, options, chatSession,
                    contextResult.emptySearch());
            progressSink.tryEmitComplete();

            // Finalize
            Message msg = messageRepository.findById(messageId).orElseThrow();
            msg.setContent(fullResponse);
            msg.setStatus(MessageStatus.COMPLETED);
            msg.setCitationsJson(citationsJson);
            msg.setVisualsJson(visualsJson);
            msg.setConceptsJson(conceptsJson);
            messageRepository.save(msg);

            // Run evidence attribution BEFORE sending done — the frontend closes the
            // SSE stream on "done", so any event sent after is silently lost.
            if (finalVisuals != null && !finalVisuals.isEmpty()) {
                try {
                    String attributionJson = attributionService.attributeEvidence(fullResponse,
                            contextResult.documents(), finalVisuals);
                    publishToken(messageId, "evidence_attribution", attributionJson);

                    // Save to DB
                    transactionTemplate.executeWithoutResult(status -> {
                        Message m = messageRepository.findById(messageId).orElse(null);
                        if (m != null) {
                            m.setEvidenceGraphJson(attributionJson);
                            messageRepository.save(m);
                        }
                    });
                } catch (Exception e) {
                    log.error("Failed to perform evidence attribution", e);
                }
            }

            publishToken(messageId, "done", "");

            // Memory injection
            boolean isMemorable = memoryGatingService.isMemorable(query, fullResponse);
            Double topScore = contextResult.topScore() != null ? contextResult.topScore() : 0.0;
            if (isMemorable && topScore >= 0.4) {
                String pairContent = "User: " + query + "\nAssistant: " + fullResponse;
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("sessionId", sessionId);
                metadata.put("conversationPairId", messageId);
                metadata.put("timestamp", System.currentTimeMillis());
                messagesVectorStore.add(List.of(new org.springframework.ai.document.Document(pairContent, metadata)));

                // Add to current episode for topic shift detection
                topicShiftDetectorService.appendAssistantResponse(sessionId, fullResponse);
            }
        } finally {
            chatGenerationManager.unregister(messageId);
        }
    }

    /**
     * Runs one LLM generation pass, streaming each token live to the client
     * over the message's token stream as it arrives, and returns the fully
     * accumulated text. Used for both the initial answer and (when needed)
     * the adaptive-RAG retry pass — see executeLlmGeneration, which emits a
     * "retry" reset event before calling this a second time so the frontend
     * clears the discarded first-pass text instead of appending onto it.
     */
    private String streamAnswer(Long messageId, String systemPrompt, String userPrompt,
            org.springframework.ai.google.genai.GoogleGenAiChatOptions options,
            ChatGenerationManager.ChatSession chatSession, boolean emptySearch) {
        try {
            publishToken(messageId, "progress", new com.accenture.intern.docmind.dto.chat.ProgressEvent(
                    com.accenture.intern.docmind.dto.chat.ProgressStage.GENERATION,
                    com.accenture.intern.docmind.dto.chat.ProgressStatus.RUNNING,
                    "Generating final answer...", null, null, null).toJson(objectMapper));
        } catch (Exception ignored) {
        }

        if (emptySearch) {
            String fallback = "I couldn't find any relevant information. Please try to be more precise.";
            String[] words = fallback.split("(?<=\\s)");
            for (String word : words) {
                if (chatSession.cancelled.get() || Thread.currentThread().isInterrupted()) {
                    throw new GenerationCancelledException(fallback);
                }
                publishToken(messageId, "message", word);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new GenerationCancelledException(fallback);
                }
            }
            return fallback;
        }

        StringBuilder fullResponse = new StringBuilder();
        java.util.concurrent.atomic.AtomicInteger tokenCount = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicLong lastSaveTime = new java.util.concurrent.atomic.AtomicLong(
                System.currentTimeMillis());

        chatClient.prompt()
                .system(systemPrompt)
                .user(userPrompt)
                .options(options)
                .stream()
                .content()
                .doOnNext(token -> {
                    if (chatSession.cancelled.get() || Thread.currentThread().isInterrupted()) {
                        throw new GenerationCancelledException(fullResponse.toString());
                    }
                    if (token != null) {
                        fullResponse.append(token);
                        publishToken(messageId, "message", token);

                        int count = tokenCount.incrementAndGet();
                        long now = System.currentTimeMillis();
                        if (count % 100 == 0 || (now - lastSaveTime.get()) > 2000) {
                            lastSaveTime.set(now);
                            messageRepository.findById(messageId).ifPresent(msg -> {
                                msg.setContent(fullResponse.toString());
                                messageRepository.save(msg);
                            });
                        }
                    }
                })
                .blockLast(); // Block until completion

        return fullResponse.toString();
    }

    private void publishToken(Long messageId, String event, String data) {
        Map<String, String> map = new HashMap<>();
        map.put("event", event);
        map.put("data", data != null ? data : "");
        try {
            String streamKey = "chat-stream:" + messageId;
            stringRedisTemplate.opsForStream().add(streamKey, map);
            stringRedisTemplate.expire(streamKey, 30, TimeUnit.MINUTES);
        } catch (Exception e) {
            log.error("Failed to publish token to stream", e);
        }
    }

    private void updateMessageStatus(Long messageId, MessageStatus status) {
        messageRepository.findById(messageId).ifPresent(msg -> {
            msg.setStatus(status);
            messageRepository.save(msg);
        });
    }

    private GenerationCancelledException extractCancelledException(Throwable e) {
        while (e != null) {
            if (e instanceof GenerationCancelledException) {
                return (GenerationCancelledException) e;
            }
            e = e.getCause();
        }
        return null;
    }
}
