package com.accenture.intern.docmind.repository;

import com.accenture.intern.docmind.entity.knowledge.KnowledgeDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface KnowledgeDocumentRepository extends JpaRepository<KnowledgeDocument, UUID> {

    boolean existsByNodeIdAndAttachmentId(UUID nodeId, Long attachmentId);

    /** Check for Wikipedia ingestions by sourceName. */
    boolean existsByNodeIdAndSessionIdAndSourceName(UUID nodeId, Long sessionId, String sourceName);

    /**
     * Returns document display names for a node.
     * Joins attachments table to get the current file_name (not a stale copy).
     * Falls back to source_name when attachment_id is null (e.g. Wikipedia).
     */
    @Query(value = """
        SELECT
            COALESCE(a.file_name, kd.source_name) AS displayName,
            kd.attachment_id                       AS attachmentId
        FROM knowledge_documents kd
        LEFT JOIN attachments a ON a.attachment_id = kd.attachment_id
        WHERE kd.node_id = :nodeId
        ORDER BY displayName
        """, nativeQuery = true)
    List<Object[]> findDocumentDisplayNames(@Param("nodeId") UUID nodeId);

    List<KnowledgeDocument> findByNodeId(UUID nodeId);
}
