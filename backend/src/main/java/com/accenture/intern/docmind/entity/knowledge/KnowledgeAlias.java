package com.accenture.intern.docmind.entity.knowledge;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

/**
 * Maps abbreviations and alternate names to a KnowledgeNode.
 *
 * Sources:
 *  REGEX      — extracted inline from text: "Dependency Injection (DI)"
 *  DICTIONARY — matched from the built-in abbreviation dictionary
 *  MANUAL     — future admin-curated entries
 *
 * Indexed on normalized_alias for fast O(1) reverse lookup:
 *   "di" → Dependency Injection node
 */
@Entity
@Table(
    name = "knowledge_aliases",
    indexes = {
        @Index(name = "idx_ka_normalized", columnList = "normalized_alias")
    },
    uniqueConstraints = @UniqueConstraint(name = "uq_ka_node_alias", columnNames = {"node_id", "normalized_alias"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class KnowledgeAlias {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "node_id", nullable = false)
    private UUID nodeId;

    /** As found in text: "DI" */
    @Column(name = "alias", nullable = false, columnDefinition = "text")
    private String alias;

    /** Lowercased: "di" — used for fast lookup */
    @Column(name = "normalized_alias", nullable = false, columnDefinition = "text")
    private String normalizedAlias;

    /** Confidence: 1.0 = certain (dictionary/regex), <1.0 = inferred */
    @Column(name = "confidence", nullable = false)
    @Builder.Default
    private double confidence = 1.0;

    /** REGEX | DICTIONARY | MANUAL */
    @Column(name = "source", nullable = false, columnDefinition = "text")
    @Builder.Default
    private String source = "DICTIONARY";
}
