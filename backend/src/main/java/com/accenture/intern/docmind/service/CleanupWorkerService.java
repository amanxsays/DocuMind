package com.accenture.intern.docmind.service;

import com.accenture.intern.docmind.aiservices.retrieval.VectorStoreService;
import com.accenture.intern.docmind.dto.job.CleanupJobPayload;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class CleanupWorkerService {

    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;
    private final CloudinaryService cloudinaryService;
    private final VectorStoreService vectorStoreService;
    private final java.util.concurrent.ExecutorService workerExecutor;

    private StreamOperations<String, Object, Object> streamOps;
    private static final String CONSUMER_GROUP = "cleanup-workers";
    private final String consumerName = "worker-" + java.util.UUID.randomUUID().toString();
    private static final String STREAM_KEY = "cleanup_jobs";
    private volatile boolean running = true;

    public CleanupWorkerService(RedisTemplate<String, Object> redisTemplate,
                                ObjectMapper objectMapper,
                                CloudinaryService cloudinaryService,
                                VectorStoreService vectorStoreService,
                                java.util.concurrent.ExecutorService workerExecutor) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.cloudinaryService = cloudinaryService;
        this.vectorStoreService = vectorStoreService;
        this.workerExecutor = workerExecutor;
    }

    @PostConstruct
    public void init() {
        streamOps = redisTemplate.opsForStream();
        try {
            streamOps.createGroup(STREAM_KEY, ReadOffset.from("0"), CONSUMER_GROUP);
        } catch (Exception e) {
            log.info("Cleanup consumer group likely exists already");
        }
        workerExecutor.submit(this::runWorker);
    }

    @PreDestroy
    public void destroy() {
        running = false;
    }

    public void runWorker() {
        while (running) {
            try {
                List<MapRecord<String, Object, Object>> records = streamOps.read(
                        Consumer.from(CONSUMER_GROUP, consumerName),
                        org.springframework.data.redis.connection.stream.StreamReadOptions.empty().block(Duration.ofSeconds(30)).count(1),
                        StreamOffset.create(STREAM_KEY, ReadOffset.lastConsumed())
                );

                if (records != null && !records.isEmpty()) {
                    for (MapRecord<String, Object, Object> record : records) {
                        processJob(record);
                    }
                } else {
                    // Try PEL if no new messages
                    records = streamOps.read(
                            Consumer.from(CONSUMER_GROUP, consumerName),
                            org.springframework.data.redis.connection.stream.StreamReadOptions.empty().count(10),
                            StreamOffset.create(STREAM_KEY, ReadOffset.from("0"))
                    );
                    if (records != null) {
                        for (MapRecord<String, Object, Object> record : records) {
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
                        Thread.sleep(1000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                } else if (!running || (e.getMessage() != null && e.getMessage().contains("STOPPING")) || (e.getMessage() != null && e.getMessage().contains("STOPPED"))) {
                    break;
                } else {
                    log.error("Error polling cleanup jobs from Redis stream", e);
                }
            }
        }
    }

    private void processJob(MapRecord<String, Object, Object> record) {
        try {
            Map<Object, Object> value = record.getValue();
            Object payloadObj = value.get("payload");

            CleanupJobPayload payload = objectMapper.convertValue(payloadObj, CleanupJobPayload.class);
            Long attachmentId = payload.getAttachmentId();
            
            log.info("Background cleanup started for attachment #{}", attachmentId);

            boolean success = true;

            // Pinecone Cleanup
            if (payload.getVectorIds() != null && !payload.getVectorIds().isEmpty()) {
                try {
                    vectorStoreService.deleteByIds(payload.getVectorIds()).block();
                    log.info("Background: deleted {} Pinecone vectors for attachment #{}", payload.getVectorIds().size(), attachmentId);
                } catch (Exception e) {
                    log.error("Background: gave up deleting {} Pinecone vectors for attachment #{}", payload.getVectorIds().size(), attachmentId, e);
                    success = false;
                }
            }

            // Cloudinary Cleanup
            if (payload.getCloudinaryPublicId() != null) {
                try {
                    cloudinaryService.deleteFile(payload.getCloudinaryPublicId(), payload.getCloudinaryResourceType());
                    log.info("Background: deleted Cloudinary asset '{}' for attachment #{}", payload.getCloudinaryPublicId(), attachmentId);
                } catch (Exception e) {
                    log.error("Background: gave up deleting Cloudinary asset '{}' for attachment #{}", payload.getCloudinaryPublicId(), attachmentId, e);
                    success = false;
                }
            }

            // ACK the message to remove it from PEL if both succeeded (or if we intentionally swallowed the error to not get stuck)
            // For now we will ACK regardless so we don't get stuck in an infinite loop on unrecoverable 404s, but ideally we'd implement DLQ.
            streamOps.acknowledge(STREAM_KEY, CONSUMER_GROUP, record.getId());

        } catch (Exception e) {
            log.error("Failed to process cleanup job from Redis stream", e);
            // We intentionally do NOT acknowledge here so it stays in the PEL and gets retried.
        }
    }
}
