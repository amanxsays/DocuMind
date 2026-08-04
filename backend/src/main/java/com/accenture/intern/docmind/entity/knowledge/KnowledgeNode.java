package com.accenture.intern.docmind.entity.knowledge;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Central node of the DocuMind Knowledge Index.
 * Every extracted concept, technology, or named entity gets a node.
 * Everything else (aliases, occurrences, relationships, media, documents) hangs off this.
 *
 * Design: stable UUID PK, normalized_name as the lookup key per session.
 * Importance is NOT stored — computed at query time so the formula can change freely.
 */
@Entity
@Table(
    name = "knowledge_nodes",
    indexes = {
        @Index(name = "idx_kn_session",    columnList = "session_id"),
        @Index(name = "idx_kn_normalized", columnList = "session_id, normalized_name"),
        @Index(name = "idx_kn_updated",    columnList = "session_id, updated_at DESC")
    },
    uniqueConstraints = @UniqueConstraint(name = "uq_kn_session_name", columnNames = {"session_id", "normalized_name"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class KnowledgeNode {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    /** The session this node belongs to. Scoped — never leaks across sessions. */
    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    /** Human-readable display form: "Dependency Injection" */
    @Column(name = "display_name", nullable = false, columnDefinition = "text")
    private String displayName;

    /** Lowercase, trimmed, punctuation-stripped: "dependency injection" */
    @Column(name = "normalized_name", nullable = false, columnDefinition = "text")
    private String normalizedName;

    /**
     * Entity type. UNKNOWN by default — will be improved by a classifier later.
     * Wrong type is worse than no type: don't force-classify ambiguous terms.
     */
    @Column(name = "type", nullable = false, columnDefinition = "text")
    @Builder.Default
    private String type = "UNKNOWN";

    /** Total number of times this node is mentioned across all chunks in this session. */
    @Column(name = "mention_count", nullable = false)
    @Builder.Default
    private int mentionCount = 0;

    /** Number of distinct source documents this node appears in. */
    @Column(name = "document_count", nullable = false)
    @Builder.Default
    private int documentCount = 0;

    /** When this node was first extracted (i.e. the document that introduced this concept). */
    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    /** Updated every time a new document mentioning this node is ingested. */
    @Column(name = "updated_at", nullable = false)
    @Builder.Default
    private LocalDateTime updatedAt = LocalDateTime.now();

    /**
     * Pre-computed importance score in [0,1].
     * Formula: 0.35×norm(mentionCount) + 0.30×norm(documentCount)
     *        + 0.20×norm(relationshipDegree) + 0.15×typeWeight
     * Recomputed after each ingestion batch by KnowledgeIndexService.
     * NULL until first computation — treat as 0.5 at query time.
     */
    @Column(name = "importance_score")
    private Double importanceScore;
}
