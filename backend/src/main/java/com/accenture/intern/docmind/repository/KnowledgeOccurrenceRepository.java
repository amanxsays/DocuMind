package com.accenture.intern.docmind.repository;

import com.accenture.intern.docmind.entity.knowledge.KnowledgeOccurrence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface KnowledgeOccurrenceRepository extends JpaRepository<KnowledgeOccurrence, UUID> {

    List<KnowledgeOccurrence> findByNodeIdOrderByLocalFrequencyDescPositionScoreDesc(UUID nodeId);

    List<KnowledgeOccurrence> findByNodeIdAndIsRepresentativeTrue(UUID nodeId);

    /** Distinct page numbers for a node — used to populate the "Appears on Pages" section. */
    @Query("SELECT DISTINCT o.pageNumber FROM KnowledgeOccurrence o WHERE o.nodeId = :nodeId AND o.pageNumber IS NOT NULL ORDER BY o.pageNumber ASC")
    List<Integer> findDistinctPagesByNodeId(@Param("nodeId") UUID nodeId);

    /** Reset all representative flags before re-selecting the best occurrence. */
    @Modifying
    @Query("UPDATE KnowledgeOccurrence o SET o.isRepresentative = FALSE WHERE o.nodeId = :nodeId AND o.sessionId = :sessionId")
    void clearRepresentativeForNode(@Param("nodeId") UUID nodeId, @Param("sessionId") Long sessionId);

    /** Select the best occurrence: max(local_frequency * position_score). */
    @Query(value = """
        SELECT id FROM knowledge_occurrences
        WHERE node_id = :nodeId AND session_id = :sessionId
        ORDER BY (local_frequency * position_score) DESC
        LIMIT 1
        """, nativeQuery = true)
    String findBestOccurrenceId(@Param("nodeId") UUID nodeId, @Param("sessionId") Long sessionId);

    @Modifying
    @Query(value = "UPDATE knowledge_occurrences SET is_representative = TRUE WHERE id = CAST(:id AS uuid)", nativeQuery = true)
    void markAsRepresentative(@Param("id") String id);
}
