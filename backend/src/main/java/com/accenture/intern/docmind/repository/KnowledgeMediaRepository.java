package com.accenture.intern.docmind.repository;

import com.accenture.intern.docmind.entity.knowledge.KnowledgeMedia;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface KnowledgeMediaRepository extends JpaRepository<KnowledgeMedia, UUID> {

    /**
     * Returns media for a node, joining document_chunks to fetch URL, caption, type.
     * This is the single source of truth — no duplicated columns here.
     */
    @Query(value = """
        SELECT
            km.id                       AS id,
            km.node_id                  AS nodeId,
            km.media_chunk_id           AS mediaChunkId,
            dc.media_url                AS mediaUrl,
            dc.thumbnail_url            AS thumbnailUrl,
            dc.media_type               AS mediaType,
            dc.source_name              AS caption
        FROM knowledge_media km
        JOIN document_chunks dc ON dc.id = km.media_chunk_id
        WHERE km.node_id = :nodeId
        ORDER BY dc.chunk_index ASC
        LIMIT 10
        """, nativeQuery = true)
    List<Object[]> findMediaWithDetails(@Param("nodeId") UUID nodeId);

    boolean existsByNodeIdAndMediaChunkId(UUID nodeId, Long mediaChunkId);

    List<KnowledgeMedia> findByNodeId(UUID nodeId);
}
