package com.accenture.intern.docmind.service;

import com.accenture.intern.docmind.dto.attachment.AttachmentDeleteResponse;
import com.accenture.intern.docmind.dto.attachment.AttachmentResponse;
import com.accenture.intern.docmind.dto.attachment.AttachmentUploadResult;
import com.accenture.intern.docmind.entity.*;
import com.accenture.intern.docmind.repository.AttachmentRepository;
import com.accenture.intern.docmind.repository.DocumentChunkRepository;
import com.accenture.intern.docmind.repository.MessageRepository;
import com.accenture.intern.docmind.repository.SessionRepository;
import com.accenture.intern.docmind.repository.UserRepository;
import com.accenture.intern.docmind.aiservices.retrieval.VectorStoreService;
import lombok.extern.slf4j.Slf4j;
import com.accenture.intern.docmind.aiservices.embedding.DocumentParserService;
import com.accenture.intern.docmind.aiservices.embedding.EmbeddingService;
import com.accenture.intern.docmind.aiservices.embedding.WikipediaIngestionService;
import com.accenture.intern.docmind.aiservices.vision.ImageVisionService;
import com.accenture.intern.docmind.aiservices.vision.SemanticImage;
import com.accenture.intern.docmind.dto.job.IngestionJobPayload;
import com.accenture.intern.docmind.entity.Job;
import com.accenture.intern.docmind.entity.JobStatus;
import com.accenture.intern.docmind.entity.JobType;
import com.accenture.intern.docmind.entity.SourceType;
import com.accenture.intern.docmind.repository.JobRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@Transactional
public class AttachmentService {

    private final AttachmentRepository attachmentRepository;
    private final com.accenture.intern.docmind.repository.ViewAttachmentRepository viewAttachmentRepository;
    private final MessageRepository messageRepository;
    private final SessionRepository sessionRepository;
    private final UserRepository userRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final VectorStoreService vectorStoreService;
    private final DocumentParserService parserService;
    private final EmbeddingService embeddingService;
    private final ImageVisionService imageVisionService;
    private final CloudinaryService cloudinaryService;
    private final WikipediaIngestionService wikipediaIngestionService;
    private final JobRepository jobRepository;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final SessionCacheService sessionCacheService;

    /**
     * Self-reference to THIS bean's Spring proxy (not the raw `this`).
     * Needed because deleteExploreAttachment() calls the @Transactional
     * deleteExploreAttachmentBlocking() from inside the same class — a
     * plain `this.deleteExploreAttachmentBlocking(...)` call bypasses the
     * proxy entirely, so @Transactional would silently never apply (Spring's
     * well-known "self-invocation" pitfall). Calling through `self` instead
     * routes back through the proxy, so the transaction interceptor runs and
     * an EntityManager gets bound to whichever thread actually executes it.
     * 
     * @Lazy breaks the circular self-dependency this would otherwise create.
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private AttachmentService self;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /** Root storage dir — always resolved to absolute path at startup */
    @Value("${app.storage.root:storage}")
    private String storageRoot;

    private Path absoluteStorageRoot;

    public AttachmentService(AttachmentRepository attachmentRepository,
            com.accenture.intern.docmind.repository.ViewAttachmentRepository viewAttachmentRepository,
            MessageRepository messageRepository,
            SessionRepository sessionRepository,
            UserRepository userRepository,
            DocumentChunkRepository documentChunkRepository,
            VectorStoreService vectorStoreService,
            DocumentParserService parserService,
            EmbeddingService embeddingService,
            ImageVisionService imageVisionService,
            CloudinaryService cloudinaryService,
            WikipediaIngestionService wikipediaIngestionService,
            JobRepository jobRepository,
            RedisTemplate<String, Object> redisTemplate,
            ObjectMapper objectMapper,
            SessionCacheService sessionCacheService) {
        this.attachmentRepository = attachmentRepository;
        this.viewAttachmentRepository = viewAttachmentRepository;
        this.messageRepository = messageRepository;
        this.sessionRepository = sessionRepository;
        this.userRepository = userRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.vectorStoreService = vectorStoreService;
        this.parserService = parserService;
        this.embeddingService = embeddingService;
        this.imageVisionService = imageVisionService;
        this.cloudinaryService = cloudinaryService;
        this.wikipediaIngestionService = wikipediaIngestionService;
        this.jobRepository = jobRepository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.sessionCacheService = sessionCacheService;
    }

    @jakarta.annotation.PostConstruct
    public void init() throws IOException {
        // Resolve relative path (e.g. "storage") to absolute based on CWD (backend/)
        absoluteStorageRoot = Paths.get(storageRoot).toAbsolutePath().normalize();
        Files.createDirectories(absoluteStorageRoot);
        System.out.println("📁 Storage root: " + absoluteStorageRoot);
    }

    // ── Upload ────────────────────────────────────────────────────────────────

    /**
     * Saves the file to the correct sub-folder under storageRoot,
     * then persists an Attachment row linked to a system Message in the given
     * session.
     */
    public Mono<AttachmentUploadResult> uploadFile(Long sessionId, String userEmail, FilePart filePart) {
        return Mono.fromCallable(() -> {
            // 1. Verify session belongs to caller
            Session session = sessionRepository.findById(sessionId)
                    .orElseThrow(() -> new RuntimeException("Session not found"));

            if (!session.getUser().getEmail().equals(userEmail)) {
                throw new RuntimeException("Access denied");
            }

            // 2. Determine type + subfolder from content-type
            String contentType = filePart.headers().getContentType() != null
                    ? filePart.headers().getContentType().toString()
                    : "application/octet-stream";

            AttachmentType type = resolveType(contentType);
            String subFolder = resolveFolder(type);

            // 3. Build destination path using the resolved absolute root
            Path dir = absoluteStorageRoot.resolve(subFolder);
            Files.createDirectories(dir);

            String originalName = filePart.filename();
            String storedName = UUID.randomUUID() + "_" + originalName;
            Path dest = dir.resolve(storedName);

            // 4. Write file to disk temporarily for parsing (blocking, hence fromCallable +
            // boundedElastic)
            filePart.transferTo(dest).block();

            byte[] fileBytes = Files.readAllBytes(dest);

            String storagePath = null;
            String publicUrl;
            String cloudinaryPublicId = null;
            String cloudinaryResourceType = null;

            // Compute SHA-256 hash of the raw bytes for exact-match deduplication
            String fileHashHex = null;
            String existingSourceUrl = null;
            try {
                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                byte[] hash = digest.digest(fileBytes);
                fileHashHex = java.util.HexFormat.of().formatHex(hash);
                existingSourceUrl = embeddingService.findExistingSourceUrlByHash(fileHashHex).block().orElse(null);
            } catch (Exception e) {
                log.warn("Hashing failed for '{}', will upload to Cloudinary: {}", originalName, e.getMessage());
            }

            if (existingSourceUrl != null) {
                log.info("'{}' matches content already in Cloudinary ({}) — skipping re-upload", originalName,
                        existingSourceUrl);
                publicUrl = existingSourceUrl;
                // cloudinaryPublicId/cloudinaryResourceType stay null: this Attachment
                // row doesn't own a distinct Cloudinary asset, so there's nothing
                // for THIS row to delete later — the original upload's row does.
            } else if (type == AttachmentType.PDF) {
                CloudinaryService.UploadResult uploaded = cloudinaryService.uploadRaw(fileBytes, "storage/pdfs",
                        originalName);
                publicUrl = uploaded.url();
                cloudinaryPublicId = uploaded.publicId();
                cloudinaryResourceType = "raw";
            } else if (type == AttachmentType.IMAGE) {
                CloudinaryService.UploadResult uploaded = cloudinaryService.uploadImage(fileBytes, "storage/images",
                        originalName);
                publicUrl = uploaded.url();
                cloudinaryPublicId = uploaded.publicId();
                cloudinaryResourceType = "image";
            } else {
                CloudinaryService.UploadResult uploaded = cloudinaryService.uploadRaw(fileBytes, "storage/others",
                        originalName);
                publicUrl = uploaded.url();
                cloudinaryPublicId = uploaded.publicId();
                cloudinaryResourceType = "raw";
            }

            // Create background Job for ingestion
            Job job = Job.builder()
                    .type(JobType.DOCUMENT_INGESTION)
                    .status(JobStatus.QUEUED)
                    .build();
            jobRepository.save(job);

            SourceType sourceTypeEnum = switch (type) {
                case PDF -> SourceType.PDF;
                case IMAGE -> SourceType.IMAGE;
                case TEXT -> SourceType.TEXT;
                default -> SourceType.OTHER;
            };

            IngestionJobPayload payload = IngestionJobPayload.builder()
                    .jobId(job.getId())
                    .sourceType(sourceTypeEnum)
                    .sourceLocation(dest.toAbsolutePath().toString())
                    .sessionId(sessionId)
                    .userId(session.getUser().getId())
                    .sourceUrl(publicUrl)
                    .fileHashHex(fileHashHex)
                    .build();

            // Synchronously mark that an ingestion is pending before queuing it
            sessionCacheService.getOrCreateState(sessionId)
                    .updateDocumentStatus(job.getId(), originalName, com.accenture.intern.docmind.dto.chat.UploadState.QUEUED);

            // Push to Redis Stream
            try {
                redisTemplate.opsForStream().add("ingestion_jobs", Map.of("payload", payload));
            } catch (Exception e) {
                log.error("Failed to serialize job payload for PDF", e);
            }

            Mono<Void> ingestionMono = Mono.empty(); // Now handled async via Redis

            long sizeBytes;
            try {
                sizeBytes = Files.size(dest);
            } catch (IOException e) {
                sizeBytes = -1L;
            }

            // 5. Create a system Message so the upload shows up in chat history/transcript
            Message systemMsg = Message.builder()
                    .session(session)
                    .role(MessageRole.USER)
                    .content("[file upload: " + originalName + "]")
                    .status(MessageStatus.COMPLETE)
                    .createdAt(LocalDateTime.now())
                    .build();
            messageRepository.save(systemMsg);

            // 6. Persist the Attachment record, linked directly to the session
            // it was uploaded in (provenance) — this row is part of DocMind's
            // shared, persistent corpus and survives even if that session is
            // later deleted (see SessionService#deleteSession).
            //
            // If THIS SAME USER already has an Attachment row for this exact
            // content (existingSourceUrl != null AND they're the owner of that
            // row), reuse it via a new ViewAttachment link instead of inserting
            // a duplicate row for bytes they've already uploaded before.
            //
            // If the duplicate content was originally uploaded by a DIFFERENT
            // user, don't reuse their row — insert a brand-new Attachment row
            // for THIS user instead (still pointing at the same Cloudinary
            // asset/publicUrl, so nothing gets re-uploaded). This keeps
            // Explore's "who owns this file" accounting correct: every user
            // who has a copy of a file gets their own deletable row, and
            // AttachmentService#deleteExploreAttachment can tell, from how many
            // rows share a url, whether it's safe to purge the underlying
            // Cloudinary asset + document_chunks + Pinecone vectors, or whether
            // it should just detach this one user's row.
            Attachment attachment = existingSourceUrl != null
                    ? attachmentRepository
                            .findFirstByUrlAndUserIdOrderByUploadedAtAsc(existingSourceUrl, session.getUser().getId())
                            .orElse(null)
                    : null;

            if (attachment != null) {
                log.info(
                        "'{}' duplicates existing attachment #{} owned by this same user — reusing it instead of inserting a new row",
                        originalName, attachment.getAttachmentId());
            } else {
                String normalized = originalName.replaceAll("\\.[^.]+$", "").toLowerCase().replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
                attachment = Attachment.builder()
                        .session(session)
                        .userId(session.getUser().getId())
                        .type(type)
                        .fileName(originalName)
                        .normalizedTitle(normalized)
                        .storagePath(storagePath)
                        .url(publicUrl)
                        .cloudinaryPublicId(cloudinaryPublicId)
                        .cloudinaryResourceType(cloudinaryResourceType)
                        .mimeType(contentType)
                        .fileSizeBytes(sizeBytes)
                        .uploadedAt(LocalDateTime.now())
                        .build();
                attachmentRepository.save(attachment);
            }

            // 7. Record this session's membership in the "View Attachments" list.
            // Unlike the Attachment row above, this join row IS deleted when the
            // session is deleted (see ViewAttachmentRepository).
            viewAttachmentRepository.save(ViewAttachment.builder()
                    .session(session)
                    .attachment(attachment)
                    .addedAt(LocalDateTime.now())
                    .build());

            AttachmentResponse response = toResponse(attachment);
            response.setJobId(job.getId());
            return new AttachmentUploadResult(response, ingestionMono);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Persists a single image extracted from inside a PDF to
     * {@code storage/images/extracted/} and returns its public {@code /files/...}
     * URL, so a citation referencing that image's chunk can render it. Returns
     * null (rather than throwing) on failure, so one bad image never fails the
     * whole PDF's ingestion.
     */
    private String saveExtractedPdfImage(DocumentParserService.ExtractedImage img, String originalPdfName,
            int imgIndex) {
        try {
            Path dir = absoluteStorageRoot.resolve("images").resolve("extracted");
            Files.createDirectories(dir);

            String ext = img.mimeType() != null && img.mimeType().contains("png") ? "png" : "jpg";
            String baseName = originalPdfName.replaceAll("[^a-zA-Z0-9.-]", "_");
            String storedName = UUID.randomUUID() + "_" + baseName + "_p" + img.pageNumber() + "_" + imgIndex + "."
                    + ext;
            Path dest = dir.resolve(storedName);

            Files.write(dest, img.imageBytes());

            String storagePath = "images/extracted/" + storedName;
            return "/files/" + storagePath;
        } catch (IOException e) {
            log.error("Failed to persist extracted PDF image (page {}): {}", img.pageNumber(), e.getMessage());
            return null;
        }
    }

    public Mono<AttachmentUploadResult> uploadWikipedia(Long sessionId, String userEmail, String url) {
        return Mono.fromCallable(() -> {
            // 1. Verify session belongs to caller
            Session session = sessionRepository.findById(sessionId)
                    .orElseThrow(() -> new RuntimeException("Session not found"));

            if (!session.getUser().getEmail().equals(userEmail)) {
                throw new RuntimeException("Access denied");
            }

            String originalName;
            String wikipediaUrl = url;
            if (url.startsWith("http")) {
                // Extract title from URL (e.g. https://en.wikipedia.org/wiki/Spider-Man ->
                // Spider-Man)
                String pageTitle = url.substring(url.lastIndexOf("/") + 1);
                originalName = java.net.URLDecoder.decode(pageTitle, java.nio.charset.StandardCharsets.UTF_8);
            } else {
                originalName = url; // Selected directly by user from frontend search
                wikipediaUrl = "https://en.wikipedia.org/wiki/" + originalName.replace(" ", "_");
            }

            // We don't fetch chunks here anymore, just queue the job.

            // Create background Job for ingestion
            Job job = Job.builder()
                    .type(JobType.DOCUMENT_INGESTION)
                    .status(JobStatus.QUEUED)
                    .build();
            jobRepository.save(job);

            IngestionJobPayload payload = IngestionJobPayload.builder()
                    .jobId(job.getId())
                    .sourceType(SourceType.WIKIPEDIA)
                    .sourceLocation(originalName) // For wikipedia, location is the title/url
                    .sessionId(sessionId)
                    .userId(session.getUser().getId())
                    .build();

            // Synchronously mark that an ingestion is pending before queuing it
            sessionCacheService.getOrCreateState(sessionId)
                    .updateDocumentStatus(job.getId(), originalName, com.accenture.intern.docmind.dto.chat.UploadState.QUEUED);

            // Push to Redis Stream
            try {
                redisTemplate.opsForStream().add("ingestion_jobs", Map.of("payload", payload));
            } catch (Exception e) {
                log.error("Failed to serialize job payload for Wikipedia", e);
            }

            Mono<Void> ingestionMono = Mono.empty(); // Handled async in worker

            // 5. Create a system Message so the link shows up in chat history/transcript
            Message systemMsg = Message.builder()
                    .session(session)
                    .role(MessageRole.USER)
                    .content("[wikipedia link: " + originalName + "]")
                    .status(MessageStatus.COMPLETE)
                    .createdAt(LocalDateTime.now())
                    .build();
            messageRepository.save(systemMsg);

            long sizeBytes = 0L;

            // 6. Persist the Attachment record, linked directly to the session
            // it was added in (provenance) — survives even if that session is
            // later deleted (see SessionService#deleteSession).
            String normalized = originalName.replaceAll("\\.[^.]+$", "").toLowerCase().replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
            Attachment attachment = Attachment.builder()
                    .session(session)
                    .userId(session.getUser().getId())
                    .type(AttachmentType.WIKIPEDIA)
                    .fileName(originalName)
                    .normalizedTitle(normalized)
                    .storagePath(wikipediaUrl)
                    .url(wikipediaUrl)
                    .mimeType("text/html")
                    .fileSizeBytes(sizeBytes)
                    .uploadedAt(LocalDateTime.now())
                    .build();
            attachmentRepository.save(attachment);

            // 7. Record this session's membership in the "View Attachments" list.
            viewAttachmentRepository.save(ViewAttachment.builder()
                    .session(session)
                    .attachment(attachment)
                    .addedAt(LocalDateTime.now())
                    .build());

            AttachmentResponse response = toResponse(attachment);
            response.setJobId(job.getId());
            return new AttachmentUploadResult(response, ingestionMono);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    // ── List ──────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<AttachmentResponse> getSessionAttachments(Long sessionId, String userEmail) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new RuntimeException("Session not found"));

        if (!session.getUser().getEmail().equals(userEmail)) {
            throw new RuntimeException("Access denied");
        }

        return viewAttachmentRepository.findAttachmentsBySessionId(sessionId).stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<AttachmentResponse> getAllGlobalAttachments(String userEmail) {
        User user = userRepository.findByEmail(userEmail);
        if (user == null) {
            throw new RuntimeException("User not found");
        }
        return attachmentRepository.findByUserIdOrderByUploadedAtDesc(user.getId()).stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    /**
     * Carries external-cleanup data (Cloudinary + Pinecone) out of the
     * transactional DB phase so the slow network calls can run after the
     * HTTP response has already been returned to the client.
     */
    private record CleanupTask(
            String cloudinaryPublicId,
            String cloudinaryResourceType,
            List<String> vectorIds,
            AttachmentDeleteResponse response) {
        boolean hasExternalCleanup() {
            return (cloudinaryPublicId != null) || (vectorIds != null && !vectorIds.isEmpty());
        }
    }

    /**
     * Deletes a single attachment from the caller's Explore view.
     * <p>
     * Phase 1 (transactional, fast ~5 ms): removes DB rows and collects
     * the Cloudinary / Pinecone IDs that need cleaning up externally.
     * The HTTP 200 is returned to the client as soon as this phase ends.
     * <p>
     * Phase 2 (background, detached): Pinecone and Cloudinary deletions
     * are pushed to the 'cleanup_jobs' Redis stream to be handled by the
     * CleanupWorkerService.
     * <p>
     * Ownership semantics (unchanged):
     * - Sole owner  → hard-delete everywhere (DB + Cloudinary + Pinecone).
     * - Shared owner → only this user's Attachment / ViewAttachment rows
     *   are removed; shared assets remain for the other users.
     */
    public Mono<AttachmentDeleteResponse> deleteExploreAttachment(Long attachmentId, String userEmail) {
        return Mono.fromCallable(() -> self.deleteDbRecordsAndCollectCleanup(attachmentId, userEmail))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnNext(cleanup -> {
                    if (cleanup.hasExternalCleanup()) {
                        com.accenture.intern.docmind.dto.job.CleanupJobPayload payload = com.accenture.intern.docmind.dto.job.CleanupJobPayload.builder()
                                .attachmentId(attachmentId)
                                .cloudinaryPublicId(cleanup.cloudinaryPublicId())
                                .cloudinaryResourceType(cleanup.cloudinaryResourceType())
                                .vectorIds(cleanup.vectorIds())
                                .build();
                        try {
                            redisTemplate.opsForStream().add("cleanup_jobs", java.util.Map.of("payload", payload));
                        } catch (Exception e) {
                            log.error("Failed to enqueue cleanup job for attachment #{}", attachmentId, e);
                        }
                    }
                })
                .map(CleanupTask::response);
    }

    /**
     * Phase 1 — transactional, DB-only.
     * Removes all database rows and returns a {@link CleanupTask} that
     * describes what still needs to be deleted externally (Cloudinary /
     * Pinecone). No network calls are made here.
     */
    @Transactional
    public CleanupTask deleteDbRecordsAndCollectCleanup(Long attachmentId, String userEmail) {
        User user = userRepository.findByEmail(userEmail);
        if (user == null) {
            throw new RuntimeException("User not found");
        }

        Attachment attachment = attachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new RuntimeException("Attachment not found"));

        if (attachment.getUserId() == null || !attachment.getUserId().equals(user.getId())) {
            throw new RuntimeException("Access denied");
        }

        String url = attachment.getUrl();
        List<Attachment> owners = url != null ? attachmentRepository.findByUrl(url) : List.of(attachment);
        int ownerCount = owners.isEmpty() ? 1 : owners.size();

        if (ownerCount <= 1) {
            // Sole owner — collect cleanup info, wipe DB rows immediately.
            String cloudinaryPublicId = attachment.getCloudinaryPublicId();
            String cloudinaryResourceType = attachment.getCloudinaryResourceType();
            if (cloudinaryPublicId == null) {
                // Dedup-reuse path: this row's own asset fields can be null even
                // though it is the sole remaining owner — fall back to sibling rows.
                for (Attachment a : owners) {
                    if (a.getCloudinaryPublicId() != null) {
                        cloudinaryPublicId = a.getCloudinaryPublicId();
                        cloudinaryResourceType = a.getCloudinaryResourceType();
                        break;
                    }
                }
            }

            List<String> vectorIds = java.util.Collections.emptyList();
            if (url != null) {
                List<DocumentChunk> chunks = documentChunkRepository.findBySourceUrl(url);
                if (!chunks.isEmpty()) {
                    vectorIds = chunks.stream()
                            .map(DocumentChunk::getVectorId)
                            .filter(java.util.Objects::nonNull)
                            .collect(Collectors.toList());

                    // Clean up Knowledge Graph orphans before deleting chunks
                    jdbcTemplate.update("DELETE FROM knowledge_occurrences WHERE chunk_id IN (SELECT id FROM document_chunks WHERE source_url = ?)", url);
                    jdbcTemplate.update("DELETE FROM knowledge_media WHERE media_chunk_id IN (SELECT id FROM document_chunks WHERE source_url = ?)", url);

                    // Delete chunk rows now (inside transaction) — vectors are
                    // cleaned up in the background after the response is sent.
                    // Using deleteAllInBatch to bypass optimistic locking checks
                    // which prevents race conditions if the UI fires multiple parallel delete requests.
                    documentChunkRepository.deleteAllInBatch(chunks);
                }
            }

            jdbcTemplate.update("DELETE FROM knowledge_documents WHERE attachment_id = ?", attachmentId);

            viewAttachmentRepository.deleteByAttachment_AttachmentId(attachmentId);
            attachmentRepository.delete(attachment);

            log.info("Attachment #{} ('{}') DB records deleted — external cleanup queued in background",
                    attachmentId, attachment.getFileName());

            return new CleanupTask(cloudinaryPublicId, cloudinaryResourceType, vectorIds,
                    AttachmentDeleteResponse.builder()
                            .attachmentId(attachmentId)
                            .fullyDeleted(true)
                            .ownerCount(ownerCount)
                            .message("File removed for everyone — no other user had it.")
                            .build());
        } else {
            // Shared — only detach this user's copy; no external cleanup needed.
            viewAttachmentRepository.deleteByAttachment_AttachmentId(attachmentId);
            attachmentRepository.delete(attachment);

            log.info("Attachment #{} ('{}') detached — {} other user(s) still reference this file",
                    attachmentId, attachment.getFileName(), ownerCount - 1);

            return new CleanupTask(null, null, java.util.Collections.emptyList(),
                    AttachmentDeleteResponse.builder()
                            .attachmentId(attachmentId)
                            .fullyDeleted(false)
                            .ownerCount(ownerCount)
                            .message("Removed from your Explore list. Kept — " + (ownerCount - 1)
                                    + " other user(s) still have this file.")
                            .build());
        }
    }



    public Mono<List<String>> searchWikipedia(String query) {
        return parserService.searchWikipedia(query);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private AttachmentType resolveType(String contentType) {
        String ct = contentType.toLowerCase();
        if (ct.contains("pdf"))
            return AttachmentType.PDF;
        if (ct.startsWith("image/"))
            return AttachmentType.IMAGE;
        if (ct.contains("text/") || ct.contains("markdown"))
            return AttachmentType.TEXT;
        return AttachmentType.OTHER;
    }

    private String resolveFolder(AttachmentType type) {
        return switch (type) {
            case PDF -> "pdfs";
            case IMAGE -> "images";
            case TEXT -> "texts";
            default -> "other";
        };
    }

    private AttachmentResponse toResponse(Attachment a) {
        return AttachmentResponse.builder()
                .attachmentId(a.getAttachmentId())
                .sessionId(a.getSession() != null ? a.getSession().getSessionId() : null)
                .userId(a.getUserId())
                .type(a.getType())
                .fileName(a.getFileName())
                .storagePath(a.getStoragePath())
                .url(a.getUrl())
                .mimeType(a.getMimeType())
                .fileSizeBytes(a.getFileSizeBytes())
                .uploadedAt(a.getUploadedAt())
                .build();
    }
}
