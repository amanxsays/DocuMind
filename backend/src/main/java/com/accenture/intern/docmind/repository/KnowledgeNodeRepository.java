package com.accenture.intern.docmind.repository;

import com.accenture.intern.docmind.entity.knowledge.KnowledgeNode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface KnowledgeNodeRepository extends JpaRepository<KnowledgeNode, UUID> {

    Optional<KnowledgeNode> findBySessionIdAndNormalizedName(Long sessionId, String normalizedName);

    List<KnowledgeNode> findBySessionIdAndNormalizedNameContainingIgnoreCase(Long sessionId, String query);

    List<KnowledgeNode> findBySessionId(Long sessionId);

    @Query("SELECT k.displayName FROM KnowledgeNode k WHERE k.sessionId = :sessionId ORDER BY k.mentionCount DESC")
    List<String> findDisplayNamesBySessionId(@Param("sessionId") Long sessionId);

    @Modifying
    @Query("UPDATE KnowledgeNode k SET k.mentionCount = k.mentionCount + :count, k.updatedAt = CURRENT_TIMESTAMP WHERE k.id = :id")
    void incrementMentionCount(@Param("id") UUID id, @Param("count") int count);

    @Modifying
    @Query("UPDATE KnowledgeNode k SET k.documentCount = k.documentCount + 1, k.updatedAt = CURRENT_TIMESTAMP WHERE k.id = :id")
    void incrementDocumentCount(@Param("id") UUID id);
}
