package com.accenture.intern.docmind.entity.knowledge;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

/**
 * Links a KnowledgeNode to a nearby media chunk.
 *
 * No duplicate columns — media_url, thumbnail_url, caption, and media_type
 * are all fetched via JOIN on document_chunks. This ensures one source of truth.
 * If a Cloudinary URL regenerates, nothing breaks here.
 *
 * Proximity rule: a media chunk is linked to a node if the media chunk's
 * chunk_index is within ±2 of any chunk in which the node was extracted.
 */
@Entity
@Table(
    name = "knowledge_media",
    indexes = {
        @Index(name = "idx_km_node",  columnList = "node_id"),
        @Index(name = "idx_km_chunk", columnList = "media_chunk_id")
    },
    uniqueConstraints = @UniqueConstraint(name = "uq_km_node_chunk", columnNames = {"node_id", "media_chunk_id"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class KnowledgeMedia {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "node_id", nullable = false)
    private UUID nodeId;

    /**
     * FK to document_chunks.id — the media chunk near this node.
     * JOIN on document_chunks to get media_url, thumbnail_url, caption, media_type.
     */
    @Column(name = "media_chunk_id", nullable = false)
    private Long mediaChunkId;
}
