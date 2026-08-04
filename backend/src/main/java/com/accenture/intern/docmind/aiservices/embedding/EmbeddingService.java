package com.accenture.intern.docmind.aiservices.embedding;

import com.accenture.intern.docmind.aiservices.retrieval.VectorStoreService;
import com.accenture.intern.docmind.aiservices.context.SuggestedQuestionsService;

import com.accenture.intern.docmind.entity.DocumentChunk;
import com.accenture.intern.docmind.repository.DocumentChunkRepository;
import lombok.extern.slf4j.Slf4j;
import com.accenture.intern.docmind.service.SessionCacheService;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;
import com.accenture.intern.docmind.dto.chat.EmbeddedDocument;
import com.accenture.intern.docmind.dto.chat.SessionUploadState;
import com.accenture.intern.docmind.dto.chat.UploadState;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import com.accenture.intern.docmind.util.FilenameNormalizer;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
public class EmbeddingService {

    private static final int CHUNK_SIZE = 1000;
    private static final int OVERLAP = 200;

    /**
     * Minimum acceptable chunk length when snapping to a paragraph/sentence
     * boundary in findBoundary() — see that method's javadoc.
     */
    private static final int MIN_CHUNK_CHARS = (int) (CHUNK_SIZE * 0.4);

    private final VectorStoreService vectorStoreService;
    private final SessionCacheService sessionCacheService;
    private final DocumentChunkRepository documentChunkRepository;
    private final SuggestedQuestionsService suggestedQuestionsService;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final com.accenture.intern.docmind.aiservices.understanding.TextEntityExtractionService textEntityExtractionService;
    private final com.accenture.intern.docmind.aiservices.knowledge.KnowledgeIndexService knowledgeIndexService;

    public EmbeddingService(VectorStoreService vectorStoreService,
            SessionCacheService sessionCacheService,
            DocumentChunkRepository documentChunkRepository,
            SuggestedQuestionsService suggestedQuestionsService,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper,
            com.accenture.intern.docmind.aiservices.understanding.TextEntityExtractionService textEntityExtractionService,
            com.accenture.intern.docmind.aiservices.knowledge.KnowledgeIndexService knowledgeIndexService) {
        this.vectorStoreService = vectorStoreService;
        this.sessionCacheService = sessionCacheService;
        this.documentChunkRepository = documentChunkRepository;
        this.suggestedQuestionsService = suggestedQuestionsService;
        this.objectMapper = objectMapper;
        this.textEntityExtractionService = textEntityExtractionService;
        this.knowledgeIndexService = knowledgeIndexService;
    }

    public Mono<Void> processAndIngest(String text, List<LayoutTextStripper.PdfTextElement> elements, String sourceType,
            String originalFileName, String sourceUrl, Long sessionId, String fileHashHex) {
        return processAndIngest(text, elements, sourceType, originalFileName, originalFileName, null, null, sessionId,
                null, sourceUrl, fileHashHex);
    }

    /**
     * Looks up whether content with this exact text already exists anywhere in
     * the corpus, and if so returns its stored sourceUrl (the Cloudinary URL
     * from whichever upload created it first).
     * <p>
     * Used by AttachmentService BEFORE uploading raw file bytes to Cloudinary:
     * if the parsed text (or, for images, the Gemini Vision description) hashes
     * to a match already on file, there's no reason to push another copy of the
     * same bytes to Cloudinary — the existing URL is reused instead, and only
     * the session re-pointing in processAndIngest()/reboostExistingChunks()
     * still happens.
     */
    public Mono<java.util.Optional<String>> findExistingSourceUrlByHash(String fileHashHex) {
        if (fileHashHex == null || fileHashHex.isBlank()) {
            return Mono.just(java.util.Optional.empty());
        }
        return Mono.fromCallable(() -> documentChunkRepository.findByContentHash(fileHashHex))
                .subscribeOn(Schedulers.boundedElastic())
                .map(existingChunks -> existingChunks.isEmpty()
                        ? java.util.Optional.<String>empty()
                        : java.util.Optional.ofNullable(existingChunks.get(0).getSourceUrl()));
    }

    public Mono<Void> processAndIngest(String text, List<LayoutTextStripper.PdfTextElement> elements, String sourceType,
            String originalFileName, String enrichedFileName, String assetClassification, com.accenture.intern.docmind.aiservices.vision.SemanticImage semanticImage,
            Long sessionId, String imageUrl, String sourceUrl, String fileHashHex) {

        log.info("=== INGESTION STARTED ===");
        log.info("SessionId={}", sessionId);
        log.info("OriginalFileName={}", originalFileName);
        log.info("EnrichedFileName={}", enrichedFileName);
        log.info("SourceType={}", sourceType);
        log.info("TextLength={}", text == null ? 0 : text.length());
        log.info("ImageUrl={}", imageUrl);

        if (text == null || text.isBlank()) {
            log.warn("Skipping ingest — empty text for '{}'", originalFileName);
            return Mono.empty();
        }

        SessionUploadState state = sessionCacheService.getOrCreateState(sessionId);
        state.setState(UploadState.EMBEDDING);
        state.addIngestedDocumentText(text);
        state.addActiveDocumentName(originalFileName);

        int docCount = state.getActiveDocumentNames().size();
        String[] ordinals = { "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
                "tenth" };
        if (docCount > 0 && docCount <= ordinals.length) {
            state.addAlias(ordinals[docCount - 1], originalFileName);
        }
        state.addAlias("latest", originalFileName);
        state.addAlias("last", originalFileName);

        String normalizedName = FilenameNormalizer.normalize(originalFileName);
        for (String token : normalizedName.split("\\s+")) {
            if (!token.isBlank()) {
                state.addAlias(token, originalFileName);
            }
        }

        // Use the exact byte hash for deduplication. Fall back to hashing text if none provided (e.g. legacy/Wikipedia).
        String contentHash = (fileHashHex != null && !fileHashHex.isBlank()) ? fileHashHex : hashContent(text);

        // Whole-document dedup: a SHA-256 of the full raw text identifies "is this
        // the exact same document as something already in the corpus" with a single
        // indexed lookup, before spending any time chunking or embedding. This only
        // catches byte-for-byte (or whitespace-for-whitespace) identical re-uploads —
        // a resume re-saved with one line changed will hash differently and ingest
        // normally, which is the intended, narrower scope here.
        return Mono.fromCallable(() -> documentChunkRepository.findByContentHash(contentHash))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(existingChunks -> {
                    if (!existingChunks.isEmpty()) {
                        return reboostExistingChunks(existingChunks, originalFileName, sessionId, state);
                    }
                    return doIngest(text, elements, sourceType, originalFileName, enrichedFileName, assetClassification,
                            semanticImage, sessionId, imageUrl, sourceUrl, contentHash, state);
                });
    }

    public Mono<Void> processAndIngestSemanticChunks(
            List<com.accenture.intern.docmind.dto.context.SemanticChunk> chunks, String originalFileName,
            String sourceUrl, Long sessionId) {
        log.info("=== SEMANTIC INGESTION STARTED ===");
        log.info("SessionId={}", sessionId);
        log.info("OriginalFileName={}", originalFileName);
        log.info("ChunksCount={}", chunks == null ? 0 : chunks.size());

        if (chunks == null || chunks.isEmpty()) {
            return Mono.empty();
        }

        SessionUploadState state = sessionCacheService.getOrCreateState(sessionId);
        state.setState(UploadState.EMBEDDING);
        state.addActiveDocumentName(originalFileName);

        int docCount = state.getActiveDocumentNames().size();
        String[] ordinals = { "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
                "tenth" };
        if (docCount > 0 && docCount <= ordinals.length) {
            state.addAlias(ordinals[docCount - 1], originalFileName);
        }
        state.addAlias("latest", originalFileName);
        state.addAlias("last", originalFileName);

        String normalizedName = FilenameNormalizer.normalize(originalFileName);
        for (String token : normalizedName.split("\\s+")) {
            if (!token.isBlank()) {
                state.addAlias(token, originalFileName);
            }
        }

        StringBuilder fullText = new StringBuilder();
        for (com.accenture.intern.docmind.dto.context.SemanticChunk chunk : chunks) {
            fullText.append(chunk.text()).append("\n");
            state.addIngestedDocumentText(chunk.text());
        }
        String contentHash = hashContent(fullText.toString());

        return Mono.fromCallable(() -> documentChunkRepository.findByContentHash(contentHash))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(existingChunks -> {
                    if (!existingChunks.isEmpty()) {
                        return reboostExistingChunks(existingChunks, originalFileName, sessionId, state);
                    }
                    return doIngestSemantic(chunks, originalFileName, normalizedName, sourceUrl, sessionId, contentHash,
                            state);
                });
    }

    private Mono<Void> doIngestSemantic(List<com.accenture.intern.docmind.dto.context.SemanticChunk> chunks,
            String originalFileName, String normalizedName, String sourceUrl, Long sessionId, String contentHash,
            SessionUploadState state) {
        List<Document> documents = chunks.stream().map(chunk -> {
            String content = "Section: " + chunk.sectionPath() + "\n\n" + chunk.text();

            Map<String, Object> metadata = new HashMap<>();
            metadata.put("sourceName", normalizedName);
            metadata.put("originalFileName", originalFileName);
            metadata.put("sourceType", chunk.sourceType().name());
            metadata.put("semanticId", chunk.semanticId());
            metadata.put("type", chunk.type().name());
            metadata.put("sectionPath", chunk.sectionPath());
            metadata.put("chunkIndex", chunk.order());
            metadata.put("sessionId", sessionId);
            if (sourceUrl != null)
                metadata.put("sourceUrl", sourceUrl);

            if (chunk.metadata() != null) {
                metadata.putAll(chunk.metadata());
            }
            if (metadata.containsKey("mediaUrl") || "IMAGE".equals(chunk.type().name())
                    || "PDF_IMAGE".equals(chunk.type().name()) || "VIDEO".equals(chunk.type().name()) || "AUDIO".equals(chunk.type().name()) || "GALLERY".equals(chunk.type().name())) {
                metadata.put("isMedia", true);
            }

            return new Document(UUID.randomUUID().toString(), content, metadata);
        }).toList();

        // Deterministic entity extraction — zero LLM calls, instant, free
        documents.forEach(doc -> {
            boolean isMedia = Boolean.TRUE.equals(doc.getMetadata().get("isMedia"));
            if (!isMedia) {
                com.accenture.intern.docmind.aiservices.understanding.SemanticChunkMetadata metadata =
                        textEntityExtractionService.extractEntities(doc.getText());
                if (metadata.entities() != null && !metadata.entities().isEmpty()) doc.getMetadata().put("entities", metadata.entities());
                if (metadata.topics() != null && !metadata.topics().isEmpty()) doc.getMetadata().put("topics", metadata.topics());
                if (metadata.objects() != null && !metadata.objects().isEmpty()) doc.getMetadata().put("objects", metadata.objects());
                if (metadata.technologies() != null && !metadata.technologies().isEmpty()) doc.getMetadata().put("technologies", metadata.technologies());
            }
        });

        return Mono.just(documents)
            .flatMap(updatedDocs -> {
                List<EmbeddedDocument> embeddedDocs = updatedDocs.stream()
                        .map(doc -> new EmbeddedDocument(doc, new float[0]))
                        .toList();

                state.setEmbeddedDocuments(embeddedDocs);
                state.setState(UploadState.INGESTING);

                Mono<Void> pineconeIngest = vectorStoreService.ingestDocuments(updatedDocs);
                Mono<Void> postgresIngest = saveChunksForKeywordSearch(updatedDocs, sessionId, chunks.get(0).sourceType().name(),
                        originalFileName, originalFileName, null, null, contentHash);

                return Mono.when(pineconeIngest, postgresIngest);
            })
            .doOnSuccess(v -> {
                log.info("SEMANTIC INGESTION SUCCESS");
                state.setState(UploadState.READY);
            })
            .doOnError(e -> {
                log.error("=== SEMANTIC INGESTION FAILED ===", e);
                state.setState(UploadState.FAILED);
            });
    }

    /**
     * The exact same content already exists in the corpus (possibly uploaded
     * into a different session entirely). Rather than re-chunk and re-embed it
     * - wasted work for content that's already searchable - re-point its
     * existing chunks at THIS session, both in Postgres (the sessionId column)
     * and in Pinecone (the mirrored sessionId metadata on each vector).
     * <p>
     * Why this matters: HybridRetrievalService boosts a chunk's relevance score
     * by SESSION_BOOST_MULTIPLIER only when the chunk's stored sessionId matches
     * the CURRENT chat session (see fuse()). A chunk permanently tied to
     * whichever session first uploaded it would never get that boost in any
     * later session, even though - from the user's point of view - they just
     * uploaded this exact file right here, right now, and reasonably expect it
     * to behave like any other fresh upload in this conversation. Re-pointing
     * sessionId to the most recent uploading session makes that true, without
     * creating duplicate rows/vectors for content that hasn't changed.
     * <p>
     * This intentionally moves the chunks rather than keeping a multi-session
     * membership list - simpler data model, and matches the actual request:
     * treat the most recent uploader's session as "the" session for the boost.
     */
    private Mono<Void> reboostExistingChunks(List<DocumentChunk> existingChunks, String sourceName, Long sessionId,
            SessionUploadState state) {
        return Mono.fromRunnable(() -> {
            String existingSourceName = existingChunks.get(0).getSourceName();
            log.info(
                    "'{}' matches existing content ('{}', {} chunks) — re-pointing to session {} for relevance boost instead of re-ingesting",
                    sourceName, existingSourceName, existingChunks.size(), sessionId);

            // 1. Update the Postgres rows directly (sessionId is the column the
            // keyword-search path's chunks carry into fuse()'s boost check).
            for (DocumentChunk chunk : existingChunks) {
                chunk.setSessionId(sessionId);
            }
            documentChunkRepository.saveAll(existingChunks);

            // 2. Mirror the same change into Pinecone. Re-add() with the same
            // vectorId (Document.id) overwrites the existing record in place
            // (same text, updated metadata) rather than creating a duplicate -
            // see IntegratedPineconeVectorStore.add(), which upserts by _id.
            List<Document> updatedVectors = existingChunks.stream()
                    .sorted(java.util.Comparator.comparing(c -> c.getChunkIndex() == null ? 0 : c.getChunkIndex()))
                    .map(chunk -> {
                        Map<String, Object> metadata = new HashMap<>();
                        metadata.put("sourceName", FilenameNormalizer.normalize(chunk.getOriginalFileName()));
                        metadata.put("originalFileName", chunk.getOriginalFileName());
                        if (chunk.getEnrichedFileName() != null)
                            metadata.put("enrichedFileName", chunk.getEnrichedFileName());
                        if (chunk.getAssetClassification() != null)
                            metadata.put("assetClassification", chunk.getAssetClassification());
                        if (chunk.getEntities() != null && chunk.getEntities().length > 0)
                            metadata.put("entities", java.util.Arrays.asList(chunk.getEntities()));
                        if (chunk.getTopics() != null && chunk.getTopics().length > 0)
                            metadata.put("topics", java.util.Arrays.asList(chunk.getTopics()));
                        if (chunk.getObjects() != null && chunk.getObjects().length > 0)
                            metadata.put("objects", java.util.Arrays.asList(chunk.getObjects()));
                        if (chunk.getTechnologies() != null && chunk.getTechnologies().length > 0)
                            metadata.put("technologies", java.util.Arrays.asList(chunk.getTechnologies()));
                        if (chunk.getRelationships() != null && chunk.getRelationships().length > 0)
                            metadata.put("relationships", java.util.Arrays.asList(chunk.getRelationships()));
                        if (chunk.getMediaType() != null)
                            metadata.put("mediaType", chunk.getMediaType());
                        metadata.put("sourceType", chunk.getSourceType());
                        metadata.put("chunkIndex", chunk.getChunkIndex() == null ? 0 : chunk.getChunkIndex());
                        metadata.put("sessionId", sessionId);
                        if (chunk.getMediaUrl() != null && !chunk.getMediaUrl().isBlank()) {
                            metadata.put("mediaUrl", chunk.getMediaUrl());
                            metadata.put("isMedia", true);
                        }
                        if (chunk.getOrigin() != null && !chunk.getOrigin().isBlank()) {
                            metadata.put("origin", chunk.getOrigin());
                        }
                        if (chunk.getProvider() != null && !chunk.getProvider().isBlank()) {
                            metadata.put("provider", chunk.getProvider());
                        }
                        if (chunk.getThumbnailUrl() != null && !chunk.getThumbnailUrl().isBlank()) {
                            metadata.put("thumbnailUrl", chunk.getThumbnailUrl());
                        }
                        if (chunk.getSourceUrl() != null && !chunk.getSourceUrl().isBlank()) {
                            metadata.put("sourceUrl", chunk.getSourceUrl());
                        }
                        return new Document(chunk.getVectorId(), chunk.getContent(), metadata);
                    })
                    .collect(java.util.stream.Collectors.toList());

            vectorStoreService.ingestDocuments(updatedVectors).subscribe(
                    v -> {
                    },
                    e -> log.error("Failed to re-point Pinecone metadata for duplicate of '{}'", sourceName, e));

            // 3. Populate the session's local chunk cache exactly like a fresh
            // upload would (see doIngest below). Without this, re-uploading
            // content that already exists ANYWHERE in the shared corpus
            // (extremely common while testing with the same sample files)
            // never populates embeddedDocuments for this session, so
            // ContextBuilderService's "answer from what was just uploaded"
            // fast path silently has nothing to use and falls through to
            // corpus-wide search regardless of how the question is phrased.
            List<EmbeddedDocument> embeddedDocs = updatedVectors.stream()
                    .map(doc -> new EmbeddedDocument(doc, new float[0]))
                    .toList();
            state.setEmbeddedDocuments(embeddedDocs);
        })
                .subscribeOn(Schedulers.boundedElastic())
                .doOnTerminate(() -> {
                    state.setState(UploadState.READY);
                })
                .then();
    }

    private Mono<Void> doIngest(String text, List<LayoutTextStripper.PdfTextElement> elements, String sourceType,
            String originalFileName, String enrichedFileName,
            String assetClassification, com.accenture.intern.docmind.aiservices.vision.SemanticImage semanticImage, Long sessionId, String imageUrl, String sourceUrl,
            String contentHash, SessionUploadState state) {
        log.info("Chunking document...");
        List<Document> documents = chunkText(text, elements, sourceType, originalFileName, enrichedFileName,
                assetClassification, semanticImage, sessionId, imageUrl, sourceUrl);
        log.info("Generated {} chunks", documents.size());

        if (!documents.isEmpty()) {
            log.info("First chunk preview: {}",
                    documents.get(0).getText().substring(
                            0,
                            Math.min(200, documents.get(0).getText().length())));
        }

        if (documents.isEmpty()) {
            log.warn("No chunks generated");
            return Mono.empty();
        }

        // Deterministic entity extraction — zero LLM calls, instant, free
        boolean isImageSource = semanticImage != null || "IMAGE".equalsIgnoreCase(sourceType) || "PDF_IMAGE".equalsIgnoreCase(sourceType);
        if (!isImageSource) {
            documents.forEach(doc -> {
                com.accenture.intern.docmind.aiservices.understanding.SemanticChunkMetadata metadata =
                        textEntityExtractionService.extractEntities(doc.getText());
                if (metadata.entities() != null && !metadata.entities().isEmpty()) doc.getMetadata().put("entities", metadata.entities());
                if (metadata.topics() != null && !metadata.topics().isEmpty()) doc.getMetadata().put("topics", metadata.topics());
                if (metadata.objects() != null && !metadata.objects().isEmpty()) doc.getMetadata().put("objects", metadata.objects());
                if (metadata.technologies() != null && !metadata.technologies().isEmpty()) doc.getMetadata().put("technologies", metadata.technologies());
            });
        }

        return Mono.just(documents)
            .flatMap(updatedDocs -> {
                List<EmbeddedDocument> embeddedDocs = updatedDocs.stream()
                        .map(doc -> new EmbeddedDocument(doc, new float[0]))
                        .toList();

                state.setEmbeddedDocuments(embeddedDocs);
                state.setState(UploadState.INGESTING);

                log.info("Calling VectorStoreService.ingestDocuments()");
                log.info("Chunks to ingest = {}", updatedDocs.size());

                Mono<Void> pineconeIngest = vectorStoreService.ingestDocuments(updatedDocs);
                Mono<Void> postgresIngest = saveChunksForKeywordSearch(updatedDocs, sessionId, sourceType, originalFileName,
                        enrichedFileName, assetClassification, semanticImage, contentHash);

                return Mono.when(pineconeIngest, postgresIngest);
            })
            .doOnSubscribe(sub -> log.info("Pinecone + Postgres ingestion subscribed"))
            .doOnSuccess(v -> {
                log.info("INGESTION SUCCESS");
                log.info("Ingested '{}' ({}) — {} chunks",
                        originalFileName,
                        sourceType,
                        documents.size());

                state.setState(UploadState.READY);
            })
            .doOnError(e -> {
                log.error("=== INGESTION FAILED ===", e);

                state.setState(UploadState.FAILED);
            });
    }

    /**
     * SHA-256 hex digest of the document's raw text, normalized (trimmed, internal
     * whitespace collapsed) so two uploads that differ only in incidental
     * whitespace
     * — e.g. a PDF re-exported with different line wrapping but identical actual
     * content — still hash identically. Not intended to catch real content edits;
     * any visible text difference should and will produce a different hash.
     */
    /**
     * Public so callers (AttachmentService) can hash extracted
     * text/vision-description
     * BEFORE uploading the original file bytes to Cloudinary, and skip that upload
     * entirely when the content already exists in the corpus under a different
     * file/session. See AttachmentService#findExistingSourceUrl.
     */
    public String hashContent(String text) {
        String normalized = text.trim().replaceAll("\\s+", " ");
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashBytes.length * 2);
            for (byte b : hashBytes) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            // SHA-256 is a standard JDK algorithm guaranteed present on every
            // conforming JVM - this branch is unreachable in practice.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Kicks off question generation in the background once ingestion is READY.
     * Deliberately fire-and-forget (subscribed here, not chained into the returned
     * Mono) so a slow or failing LLM call never delays or breaks the ingestion
     * response — the suggested-questions endpoint is polled separately by the
     * frontend and just reports GENERATING until this finishes.
     */
    public void triggerSuggestedQuestionGeneration(Long sessionId, SessionUploadState state) {
        state.setQuestionsStatus(SessionUploadState.SuggestedQuestionsStatus.GENERATING);
        suggestedQuestionsService.generateForSession(sessionId)
                .subscribe(
                        questions -> {
                            state.setSuggestedQuestions(questions);
                            state.setQuestionsStatus(questions.isEmpty()
                                    ? SessionUploadState.SuggestedQuestionsStatus.FAILED
                                    : SessionUploadState.SuggestedQuestionsStatus.READY);
                        },
                        e -> {
                            log.warn("Suggested-question generation errored for session {}: {}", sessionId,
                                    e.getMessage());
                            state.setQuestionsStatus(SessionUploadState.SuggestedQuestionsStatus.FAILED);
                        });
    }

    @SuppressWarnings("unchecked")
    private String[] getArrayMetadata(Document doc, String key) {
        if (doc.getMetadata().containsKey(key)) {
            Object obj = doc.getMetadata().get(key);
            if (obj instanceof List) {
                return ((List<String>) obj).toArray(new String[0]);
            }
        }
        return null;
    }

    /**
     * Mirrors each chunk into Postgres so HybridRetrievalService can run keyword
     * (BM25-style) search alongside the Pinecone dense search. This is the lexical
     * half of hybrid retrieval — see DocumentChunkRepository.keywordSearch.
     */
    private Mono<Void> saveChunksForKeywordSearch(List<Document> documents, Long sessionId,
            String sourceType, String originalFileName, String enrichedFileName,
            String assetClassification, com.accenture.intern.docmind.aiservices.vision.SemanticImage semanticImage, String contentHash) {
        return Mono.fromRunnable(() -> {
            List<DocumentChunk> rows = documents.stream()
                    .map(doc -> {
                        String boundingBoxesJson = null;
                        if (doc.getMetadata().containsKey("boundingBoxes")) {
                            Object bboxes = doc.getMetadata().get("boundingBoxes");
                            if (bboxes instanceof String) {
                                boundingBoxesJson = (String) bboxes;
                            } else {
                                try {
                                    boundingBoxesJson = objectMapper.writeValueAsString(bboxes);
                                } catch (Exception e) {
                                    log.warn("Failed to serialize bounding boxes", e);
                                }
                            }
                        }
                        return DocumentChunk.builder()
                                .vectorId(doc.getId())
                                .sessionId(sessionId)
                                .content(doc.getText())
                                .sourceName(FilenameNormalizer.normalize(originalFileName))
                                .originalFileName(originalFileName)
                                .enrichedFileName(enrichedFileName)
                                .assetClassification(assetClassification)
                                .entities(getArrayMetadata(doc, "entities"))
                                .topics(getArrayMetadata(doc, "topics"))
                                .objects(getArrayMetadata(doc, "objects"))
                                .technologies(getArrayMetadata(doc, "technologies"))
                                .relationships(getArrayMetadata(doc, "relationships"))
                                .mediaType((String) doc.getMetadata().get("mediaType"))
                                .origin((String) doc.getMetadata().get("origin"))
                                .provider((String) doc.getMetadata().get("provider"))
                                .sourceType(sourceType)
                                .contentHash(contentHash)
                                .chunkIndex(((Number) doc.getMetadata().getOrDefault("chunkIndex", 0)).intValue())
                                .totalChunks(((Number) doc.getMetadata().getOrDefault("totalChunks", 0)).intValue())
                                .mediaUrl((String) doc.getMetadata().get("mediaUrl"))
                                .thumbnailUrl((String) doc.getMetadata().get("thumbnailUrl"))
                                .sourceUrl((String) doc.getMetadata().get("sourceUrl"))
                                .boundingBoxes(boundingBoxesJson)
                                .page((Integer) doc.getMetadata().get("page"))
                                .sectionPath((String) doc.getMetadata().get("sectionPath"))
                                .heading((String) doc.getMetadata().get("heading"))
                                .charStart((Integer) doc.getMetadata().get("charStart"))
                                .charEnd((Integer) doc.getMetadata().get("charEnd"))
                                .createdAt(LocalDateTime.now())
                                .build();
                    })
                    .toList();
            documentChunkRepository.saveAll(rows);
            // Fire-and-forget: build Knowledge Index from newly saved chunks.
            // Scheduled on a NEW boundedElastic thread so it does NOT block
            // the current Reactor pipeline (and thus does not delay the LLM response).
            // saveAll() has already completed above, so rows have real IDs and are committed.
            final List<com.accenture.intern.docmind.entity.DocumentChunk> savedRows = rows;
            reactor.core.scheduler.Schedulers.boundedElastic().schedule(() ->
                knowledgeIndexService.indexDocument(savedRows, sessionId, null, originalFileName)
            );
        })
                .subscribeOn(Schedulers.boundedElastic())
                .then();
    }

    /**
     * Splits text into ~CHUNK_SIZE-character windows with OVERLAP carried between
     * consecutive chunks — same shape as before — but now snaps chunk boundaries to
     * paragraph and sentence breaks instead of the nearest space/newline. The old
     * approach could (and regularly did) cut a chunk off mid-sentence or mid-table
     * row, which hurts both the embedding (it represents a fragment, not a coherent
     * idea) and the cross-encoder's ability to judge relevance.
     * <p>
     * Strategy, in priority order, for where to end a chunk:
     * 1. The last paragraph break (blank line) before the CHUNK_SIZE budget — keeps
     * whole paragraphs together whenever the budget allows it.
     * 2. The last sentence boundary (. ! ? followed by whitespace) before the
     * budget — used when a single paragraph is longer than CHUNK_SIZE.
     * // punctuation at all (a single very long line, code, etc.).
     */
    private record DetectedHeading(String text, int docCharStart, int docCharEnd, int level) {
    }

    /**
     * @deprecated Superseded by {@link BlockClassifier} +
     *             {@link SemanticChunkBuilder}.
     *             Kept as a fallback for plain-text ingestion paths where no
     *             PdfTextElements are available.
     */
    @Deprecated(since = "semantic-chunker")
    private List<DetectedHeading> detectHeadings(List<LayoutTextStripper.PdfTextElement> elements) {
        if (elements == null || elements.isEmpty())
            return List.of();

        List<Float> fontSizes = elements.stream().map(e -> e.fontSize()).sorted().toList();
        if (fontSizes.isEmpty())
            return List.of();
        float medianFontSize = fontSizes.get(fontSizes.size() / 2);
        float maxFontSize = fontSizes.get(fontSizes.size() - 1);

        List<DetectedHeading> headings = new ArrayList<>();
        for (LayoutTextStripper.PdfTextElement el : elements) {
            if (el.text() == null || el.text().trim().isEmpty() || el.text().length() < 3 || el.text().length() > 200)
                continue;

            float fs = el.fontSize();
            if (fs > medianFontSize * 1.15f) {
                int level;
                if (fs >= maxFontSize * 0.9f)
                    level = 1;
                else if (fs >= maxFontSize * 0.75f)
                    level = 2;
                else
                    level = 3;

                String cleanText = el.text().trim().replaceAll("\\s+", " ");
                headings.add(new DetectedHeading(cleanText, el.docCharStart(), el.docCharEnd(), level));
            }
        }
        return headings;
    }

    /**
     * @deprecated Legacy character-cursor chunker.
     *             Only called when BlockClassifier returns 0 blocks (e.g., PDFs
     *             with no
     *             extractable layout elements or plain-text ingestion paths).
     */
    @Deprecated(since = "semantic-chunker")
    private List<Document> chunkTextLegacy(String text,
            List<LayoutTextStripper.PdfTextElement> elements,
            String sourceType, String originalFileName,
            String enrichedFileName, String assetClassification,
            com.accenture.intern.docmind.aiservices.vision.SemanticImage semanticImage, Long sessionId,
            String imageUrl, String sourceUrl) {
        List<Document> chunks = new ArrayList<>();
        if (text == null || text.isBlank())
            return chunks;

        int totalLen = text.length();
        int cursor = 0;
        int chunkIndex = 0;
        String previousChunk = null;

        while (cursor < totalLen) {
            int end = Math.min(cursor + CHUNK_SIZE, totalLen);
            if (end < totalLen) {
                int snap = findBoundary(text, cursor, end);
                if (snap > cursor)
                    end = snap;
            }
            if (end <= cursor) {
                end = Math.min(cursor + CHUNK_SIZE, totalLen);
                if (end <= cursor)
                    break;
            }

            String chunk = text.substring(cursor, end).strip();
            if (!chunk.isEmpty() && !chunk.equals(previousChunk)) {
                Map<String, Object> meta = new HashMap<>();
                meta.put("sourceType", sourceType);
                meta.put("sourceName", FilenameNormalizer.normalize(originalFileName));
                meta.put("originalFileName", originalFileName);
                if (enrichedFileName != null)
                    meta.put("enrichedFileName", enrichedFileName);
                if (assetClassification != null)
                    meta.put("assetClassification", assetClassification);
                if (semanticImage != null) {
                    if (semanticImage.entities() != null && !semanticImage.entities().isEmpty()) meta.put("entities", semanticImage.entities());
                    if (semanticImage.topics() != null && !semanticImage.topics().isEmpty()) meta.put("topics", semanticImage.topics());
                    if (semanticImage.objects() != null && !semanticImage.objects().isEmpty()) meta.put("objects", semanticImage.objects());
                    if (semanticImage.technologies() != null && !semanticImage.technologies().isEmpty()) meta.put("technologies", semanticImage.technologies());
                    if (semanticImage.relationships() != null && !semanticImage.relationships().isEmpty()) meta.put("relationships", semanticImage.relationships());
                    if (semanticImage.imageType() != null && !semanticImage.imageType().isBlank()) meta.put("mediaType", "IMAGE");
                }
                meta.put("chunkIndex", chunkIndex);
                meta.put("sessionId", sessionId);
                if (imageUrl != null && !imageUrl.isBlank()) {
                    meta.put("mediaUrl", imageUrl);
                }
                if ("IMAGE".equalsIgnoreCase(sourceType) || "PDF_IMAGE".equalsIgnoreCase(sourceType) || (imageUrl != null && !imageUrl.isBlank())) {
                    meta.put("isMedia", true);
                    meta.put("origin", "PDF");
                    meta.put("provider", "Uploaded Document");
                    if (!meta.containsKey("mediaType")) meta.put("mediaType", "IMAGE");
                }
                if (sourceUrl != null && !sourceUrl.isBlank())
                    meta.put("sourceUrl", sourceUrl);
                if (chunkIndex > 0)
                    meta.put("previousChunk", chunkIndex - 1);
                chunks.add(new Document(UUID.randomUUID().toString(), chunk, meta));
                previousChunk = chunk;
                chunkIndex++;
            }
            int nextCursor = end - OVERLAP;
            if (nextCursor <= cursor)
                nextCursor = end;
            cursor = nextCursor;
        }

        int total = chunks.size();
        for (Document doc : chunks)
            doc.getMetadata().put("totalChunks", total);
        return chunks;
    }

    /**
     * Entry point for PDF chunking.
     * Replaces the old character-cursor loop with a semantic block pipeline:
     *
     * PdfTextElements
     * → BlockClassifier (merge + classify)
     * → SemanticChunkBuilder (group into semantic chunks)
     * → List<Document>
     *
     * Falls back to the deprecated character-cursor chunker if the element
     * list is null or empty (e.g. plain-text ingestion paths).
     */
    private List<Document> chunkText(String text,
            List<LayoutTextStripper.PdfTextElement> elements,
            String sourceType, String originalFileName,
            String enrichedFileName, String assetClassification,
            com.accenture.intern.docmind.aiservices.vision.SemanticImage semanticImage, Long sessionId,
            String imageUrl, String sourceUrl) {

        // If no layout elements, fall back to legacy character chunker
        if (elements == null || elements.isEmpty()) {
            log.warn("No layout elements available for '{}' — falling back to character-cursor chunker",
                    originalFileName);
            return chunkTextLegacy(text, null, sourceType, originalFileName, enrichedFileName,
                    assetClassification, semanticImage, sessionId, imageUrl, sourceUrl);
        }

        // Compute page heights from the elements (LayoutTextStripper stores them
        // internally;
        // here we approximate from element bboxes if the stripper didn't expose them
        // directly).
        // The caller passes pageHeights via DocumentParserService — for now we derive
        // them.
        Map<Integer, Float> pageHeights = new java.util.HashMap<>();
        for (LayoutTextStripper.PdfTextElement el : elements) {
            // Use the max Y seen per page as a proxy for page height (conservative lower
            // bound)
            pageHeights.merge(el.pageNumber(), el.bbox().y() + el.bbox().height(), Math::max);
        }

        List<DocumentBlock> blocks = BlockClassifier.classify(elements, pageHeights);
        if (blocks.isEmpty()) {
            log.warn("BlockClassifier returned 0 blocks for '{}' — falling back to legacy chunker", originalFileName);
            return chunkTextLegacy(text, elements, sourceType, originalFileName, enrichedFileName,
                    assetClassification, semanticImage, sessionId, imageUrl, sourceUrl);
        }

        List<Document> docs = SemanticChunkBuilder.build(blocks, sourceType, originalFileName,
                enrichedFileName, assetClassification, null, sessionId, sourceUrl, objectMapper);
        
        if (semanticImage != null) {
            for (Document doc : docs) {
                if (semanticImage.entities() != null && !semanticImage.entities().isEmpty()) doc.getMetadata().put("entities", semanticImage.entities());
                if (semanticImage.topics() != null && !semanticImage.topics().isEmpty()) doc.getMetadata().put("topics", semanticImage.topics());
                if (semanticImage.objects() != null && !semanticImage.objects().isEmpty()) doc.getMetadata().put("objects", semanticImage.objects());
                if (semanticImage.technologies() != null && !semanticImage.technologies().isEmpty()) doc.getMetadata().put("technologies", semanticImage.technologies());
                if (semanticImage.relationships() != null && !semanticImage.relationships().isEmpty()) doc.getMetadata().put("relationships", semanticImage.relationships());
                if (semanticImage.imageType() != null && !semanticImage.imageType().isBlank()) doc.getMetadata().put("mediaType", "IMAGE");
            }
        }

        // Attach isMedia and mediaUrl if this is an image-backed chunk
        boolean isImageType = "IMAGE".equalsIgnoreCase(sourceType) || "PDF_IMAGE".equalsIgnoreCase(sourceType);
        for (Document doc : docs) {
            if (imageUrl != null && !imageUrl.isBlank()) {
                doc.getMetadata().put("mediaUrl", imageUrl);
            }
            if (isImageType || doc.getMetadata().containsKey("mediaUrl")) {
                doc.getMetadata().put("isMedia", true);
                doc.getMetadata().put("origin", "PDF");
                doc.getMetadata().put("provider", "Uploaded Document");
                if (!doc.getMetadata().containsKey("mediaType")) doc.getMetadata().put("mediaType", "IMAGE");
            }
        }

        return docs;
    }

    /**
     * Finds the best place to end a chunk that starts at {@code cursor} and would
     * otherwise be cut off at {@code limit}. Tries paragraph break, then sentence
     * end, then falls back to the original whitespace-snapping behavior. A
     * candidate is only accepted if it leaves a chunk of at least MIN_CHUNK_CHARS —
     * otherwise a stray blank line or sentence end very early in the window would
     * produce a tiny chunk and barely advance the cursor, which both wastes chunks
     * and (in pathological text with many blank lines close together) risks an
     * extremely slow crawl through the document.
     */
    private int findBoundary(String text, int cursor, int limit) {
        int minEnd = cursor + MIN_CHUNK_CHARS;

        int paragraphBreak = text.lastIndexOf("\n\n", limit);
        if (paragraphBreak >= minEnd) {
            return paragraphBreak + 2; // include the break itself, point past it
        }

        int sentenceEnd = lastSentenceEnd(text, cursor, limit);
        if (sentenceEnd >= minEnd) {
            return sentenceEnd;
        }

        int newlineSnap = text.lastIndexOf('\n', limit);
        if (newlineSnap >= minEnd) {
            return newlineSnap;
        }

        int spaceSnap = text.lastIndexOf(' ', limit);
        if (spaceSnap >= minEnd) {
            return spaceSnap;
        }

        // Nothing met the minimum-size bar — better to take the hard limit than to
        // produce a tiny chunk or stall, same as the original implementation's
        // ultimate fallback.
        return limit;
    }

    /**
     * Scans backward from {@code limit} for the end of a sentence — '.', '!', or
     * '?' immediately followed by whitespace (or end of the searched range) — and
     * returns the index just past the punctuation + whitespace, so the next chunk
     * starts cleanly on a new sentence.
     */
    private int lastSentenceEnd(String text, int cursor, int limit) {
        for (int i = Math.min(limit, text.length()) - 1; i > cursor; i--) {
            char c = text.charAt(i);
            if ((c == '.' || c == '!' || c == '?')
                    && (i + 1 >= text.length() || Character.isWhitespace(text.charAt(i + 1)))) {
                return i + 1;
            }
        }
        return -1;
    }
}
