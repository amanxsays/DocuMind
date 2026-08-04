package com.accenture.intern.docmind.entity.knowledge;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

/**
 * Co-occurrence edge between two KnowledgeNodes.
 *
 * Only raw statistics are stored. Weight is computed at query time:
 *   weight = (co_occurrence_count × 1.0) + (same_sentence_count × 3.0) + (same_section_count × 1.5)
 *
 * This makes the formula freely tunable without any data migration.
 *
 * Noise filter: relationships with co_occurrence_count < 2 are excluded from the drawer.
 * Both directions are stored (A→B and B→A) so queries are always single-sided.
 */
@Entity
@Table(
    name = "knowledge_relationships",
    indexes = {
        @Index(name = "idx_kr_source", columnList = "source_node_id"),
        @Index(name = "idx_kr_target", columnList = "target_node_id")
    },
    uniqueConstraints = @UniqueConstraint(name = "uq_kr_pair", columnNames = {"source_node_id", "target_node_id"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class KnowledgeRelationship {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "source_node_id", nullable = false)
    private UUID sourceNodeId;

    @Column(name = "target_node_id", nullable = false)
    private UUID targetNodeId;

    /** Number of chunks in which both nodes appear. */
    @Column(name = "co_occurrence_count", nullable = false)
    @Builder.Default
    private int coOccurrenceCount = 1;

    /**
     * Number of times both nodes appeared in the same sentence
     * (same chunk AND same sentence_index). Weighted 3× in relationship scoring.
     */
    @Column(name = "same_sentence_count", nullable = false)
    @Builder.Default
    private int sameSentenceCount = 0;

    /**
     * Number of times both nodes appeared under the same section_path.
     * Weighted 1.5× in relationship scoring.
     */
    @Column(name = "same_section_count", nullable = false)
    @Builder.Default
    private int sameSectionCount = 0;
}
