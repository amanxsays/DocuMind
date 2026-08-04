package com.accenture.intern.docmind.repository;

import com.accenture.intern.docmind.entity.knowledge.KnowledgeAlias;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface KnowledgeAliasRepository extends JpaRepository<KnowledgeAlias, UUID> {

    List<KnowledgeAlias> findByNodeId(UUID nodeId);

    Optional<KnowledgeAlias> findByNormalizedAlias(String normalizedAlias);

    boolean existsByNodeIdAndNormalizedAlias(UUID nodeId, String normalizedAlias);
}
