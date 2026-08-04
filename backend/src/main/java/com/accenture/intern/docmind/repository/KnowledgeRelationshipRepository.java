package com.accenture.intern.docmind.repository;

import com.accenture.intern.docmind.entity.knowledge.KnowledgeRelationship;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface KnowledgeRelationshipRepository extends JpaRepository<KnowledgeRelationship, UUID> {

    Optional<KnowledgeRelationship> findBySourceNodeIdAndTargetNodeId(UUID sourceNodeId, UUID targetNodeId);

    /**
     * Returns relationships for a node with at least 2 co-occurrences (noise filter),
     * ordered by computed weight descending.
     * weight = co_occurrence_count + (same_sentence_count * 3) + (same_section_count * 1.5)
     */
    @Query(value = """
        SELECT * FROM knowledge_relationships
        WHERE source_node_id = :nodeId AND co_occurrence_count >= 2
        ORDER BY (co_occurrence_count + (same_sentence_count * 3) + (same_section_count * 1.5)) DESC
        LIMIT 15
        """, nativeQuery = true)
    List<KnowledgeRelationship> findTopRelationships(@Param("nodeId") UUID nodeId);

    @Modifying
    @Query(value = """
        INSERT INTO knowledge_relationships (id, source_node_id, target_node_id, co_occurrence_count, same_sentence_count, same_section_count)
        VALUES (gen_random_uuid(), :sourceId, :targetId, 1, :sameSentence, :sameSection)
        ON CONFLICT (source_node_id, target_node_id) DO UPDATE
        SET co_occurrence_count  = knowledge_relationships.co_occurrence_count + 1,
            same_sentence_count  = knowledge_relationships.same_sentence_count + :sameSentence,
            same_section_count   = knowledge_relationships.same_section_count  + :sameSection
        """, nativeQuery = true)
    void upsertRelationship(
        @Param("sourceId") UUID sourceId,
        @Param("targetId") UUID targetId,
        @Param("sameSentence") int sameSentence,
        @Param("sameSection") int sameSection
    );
}
