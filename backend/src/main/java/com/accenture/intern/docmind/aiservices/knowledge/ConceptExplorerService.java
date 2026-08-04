package com.accenture.intern.docmind.aiservices.knowledge;

import com.accenture.intern.docmind.dto.knowledge.ConceptDTO;
import com.accenture.intern.docmind.dto.knowledge.ConceptDTOMapper;
import com.accenture.intern.docmind.entity.knowledge.*;
import com.accenture.intern.docmind.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Query side of the Knowledge Index.
 *
 * Pattern: Repository → DTO Mapper → ConceptDTO.
 * Not one giant SQL. Each repository call is focused and readable.
 * The frontend never notices the difference.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConceptExplorerService {

    private final KnowledgeNodeRepository         nodeRepo;
    private final KnowledgeAliasRepository        aliasRepo;
    private final KnowledgeOccurrenceRepository   occurrenceRepo;
    private final KnowledgeRelationshipRepository relationshipRepo;
    private final KnowledgeMediaRepository        mediaRepo;
    private final KnowledgeDocumentRepository     documentRepo;

    /**
     * Looks up a concept by display name or alias, returns a fully populated ConceptDTO.
     * Returns empty if the concept is not in the Knowledge Index for this session.
     */
    public Optional<ConceptDTO> findConcept(Long sessionId, String conceptName) {
        if (conceptName == null || conceptName.isBlank()) return Optional.empty();

        String normalized = AliasExtractorUtil.normalize(conceptName);

        // 1. Try direct node lookup
        Optional<KnowledgeNode> nodeOpt = nodeRepo.findBySessionIdAndNormalizedName(sessionId, normalized);

        // 2. Fallback: try alias lookup (e.g. user typed "DI" → resolves to "Dependency Injection")
        if (nodeOpt.isEmpty()) {
            nodeOpt = aliasRepo.findByNormalizedAlias(normalized)
                    .flatMap(alias -> nodeRepo.findById(alias.getNodeId()))
                    .filter(n -> n.getSessionId().equals(sessionId));
        }

        // 3. Fallback: partial match (e.g. user clicked "Cristiano" → finds "Cristiano Ronaldo")
        if (nodeOpt.isEmpty()) {
            List<KnowledgeNode> partialMatches = nodeRepo.findBySessionIdAndNormalizedNameContainingIgnoreCase(sessionId, normalized);
            if (!partialMatches.isEmpty()) {
                partialMatches.sort(java.util.Comparator.comparingInt(n -> n.getNormalizedName().length()));
                nodeOpt = Optional.of(partialMatches.get(0));
            }
        }

        if (nodeOpt.isEmpty()) {
            log.debug("[ConceptExplorer] No node found for '{}' in session {}", conceptName, sessionId);
            return Optional.empty();
        }

        KnowledgeNode node = nodeOpt.get();
        UUID nodeId = node.getId();

        // 4. Fetch all related data via focused repository calls
        List<KnowledgeOccurrence>    occurrences   = occurrenceRepo.findByNodeIdOrderByLocalFrequencyDescPositionScoreDesc(nodeId);
        List<Integer>                pages         = occurrenceRepo.findDistinctPagesByNodeId(nodeId);
        List<KnowledgeRelationship>  relationships = relationshipRepo.findTopRelationships(nodeId);
        List<Object[]>               mediaRows     = mediaRepo.findMediaWithDetails(nodeId);
        List<Object[]>               documentRows  = documentRepo.findDocumentDisplayNames(nodeId);
        List<KnowledgeAlias>         aliases       = aliasRepo.findByNodeId(nodeId);

        // 5. Resolve related node display names
        List<ConceptDTO.RelatedConcept> related = relationships.stream()
                .map(r -> {
                    double weight = r.getCoOccurrenceCount() * 1.0
                                  + r.getSameSentenceCount() * 3.0
                                  + r.getSameSectionCount()  * 1.5;
                    String relatedName = nodeRepo.findById(r.getTargetNodeId())
                            .map(KnowledgeNode::getDisplayName)
                            .orElse(null);
                    if (relatedName == null) return null;
                    return new ConceptDTO.RelatedConcept(relatedName, weight);
                })
                .filter(java.util.Objects::nonNull)
                .toList();

        // 6. Map to DTO
        return Optional.of(ConceptDTOMapper.map(node, occurrences, pages, related, mediaRows, documentRows, aliases));
    }

    /**
     * Returns all concept display names for a session, ordered by mention count descending.
     * Used by the streaming layer to build the concept highlight regex.
     */
    public List<String> getConceptNames(Long sessionId) {
        return nodeRepo.findDisplayNamesBySessionId(sessionId);
    }
}
