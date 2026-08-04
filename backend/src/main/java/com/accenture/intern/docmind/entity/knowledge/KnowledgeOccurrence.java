package com.accenture.intern.docmind.entity.knowledge;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

/**
 * Every time a KnowledgeNode appears in a chunk, an occurrence is recorded.
 *
 * This is the richness source for the Concept Explorer:
 *  - snippet text for the drawer
 *  - page numbers
 *  - sentence_index enables "same sentence" relationship detection
 *  - position_score + local_frequency determine the representative snippet
 *
 * Representative snippet selection (after each document is indexed):
 *   Best occurrence = MAX(local_frequency × position_score) per node
 */
@Entity
@Table(
    name = "knowledge_occurrences",
    indexes = {
        @Index(name = "idx_ko_node",  columnList = "node_id"),
        @Index(name = "idx_ko_chunk", columnList = "chunk_id")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class KnowledgeOccurrence {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "node_id", nullable = false)
    private UUID nodeId;

    /** The document_chunks row this occurrence came from. */
    @Column(name = "chunk_id", nullable = false)
    private Long chunkId;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    /** Page number as stored in the chunk (may be null for web content). */
    @Column(name = "page_number")
    private Integer pageNumber;

    /** E.g. "Introduction > Motivation" — from the chunk's section_path field. */
    @Column(name = "section_path", columnDefinition = "text")
    private String sectionPath;

    /**
     * 0-based index of the sentence within the chunk where this entity was found.
     * Enables "same sentence" co-occurrence weight: if two nodes share sentence_index
     * in the same chunk, their relationship is much stronger than just sharing a chunk.
     */
    @Column(name = "sentence_index")
    private Integer sentenceIndex;

    /** Character offset within the chunk content (for future jump-to-mention). */
    @Column(name = "char_offset")
    private Integer charOffset;

    /** ~200-char window of text around the mention. The visible snippet in the drawer. */
    @Column(name = "snippet", columnDefinition = "text")
    private String snippet;

    /** How many times this entity appears in this specific chunk. */
    @Column(name = "local_frequency", nullable = false)
    @Builder.Default
    private int localFrequency = 1;

    /**
     * 1.0 = mentioned at top of chunk, 0.0 = mentioned at bottom.
     * Earlier mentions in a chunk tend to be more definitional/representative.
     */
    @Column(name = "position_score", nullable = false)
    @Builder.Default
    private double positionScore = 0.5;

    /**
     * True for exactly ONE occurrence per node+session — the one with highest
     * (local_frequency × position_score). This is the snippet shown prominently
     * in the Concept Explorer drawer.
     */
    @Column(name = "is_representative", nullable = false)
    @Builder.Default
    private boolean isRepresentative = false;
}
