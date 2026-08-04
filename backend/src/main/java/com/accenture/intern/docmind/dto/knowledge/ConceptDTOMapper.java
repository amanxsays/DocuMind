package com.accenture.intern.docmind.dto.knowledge;

import com.accenture.intern.docmind.entity.knowledge.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps raw repository data to ConceptDTO.
 * Keeps mapping logic out of both the service layer and the entity layer.
 */
public final class ConceptDTOMapper {

    private ConceptDTOMapper() {}

    public static ConceptDTO map(
            KnowledgeNode             node,
            List<KnowledgeOccurrence> occurrences,
            List<Integer>             pages,
            List<ConceptDTO.RelatedConcept> related,
            List<Object[]>            mediaRows,
            List<Object[]>            documentRows,
            List<KnowledgeAlias>      aliases
    ) {
        // Compute importance: not stored, always fresh
        int mentionCount  = node.getMentionCount();
        int documentCount = node.getDocumentCount();
        double coSum = related.stream().mapToDouble(ConceptDTO.RelatedConcept::weight).sum();
        double importance = Math.min(1.0,
                (mentionCount * 0.5 + documentCount * 3.0 + coSum * 0.2) / 100.0);

        // Build snippets: representative first, then the rest
        List<ConceptDTO.Snippet> snippets = new ArrayList<>();
        occurrences.stream()
                .filter(KnowledgeOccurrence::isRepresentative)
                .map(o -> new ConceptDTO.Snippet(o.getSnippet(), o.getPageNumber(), true))
                .forEach(snippets::add);
        occurrences.stream()
                .filter(o -> !o.isRepresentative() && o.getSnippet() != null && !o.getSnippet().isBlank())
                .limit(4)
                .map(o -> new ConceptDTO.Snippet(o.getSnippet(), o.getPageNumber(), false))
                .forEach(snippets::add);

        // Map media rows (Object[] from native query)
        List<ConceptDTO.MediaItem> media = mediaRows.stream()
                .map(row -> new ConceptDTO.MediaItem(
                        str(row[2]),   // mediaUrl
                        str(row[3]),   // thumbnailUrl
                        str(row[4]),   // mediaType
                        str(row[5])    // caption
                ))
                .filter(m -> m.mediaUrl() != null && !m.mediaUrl().isBlank())
                .toList();

        // Map document display names (Object[] from native query)
        List<String> documents = documentRows.stream()
                .map(row -> str(row[0]))
                .filter(s -> s != null && !s.isBlank())
                .distinct()
                .toList();

        // Map aliases
        List<ConceptDTO.AliasItem> aliasItems = aliases.stream()
                .map(a -> new ConceptDTO.AliasItem(a.getAlias(), a.getSource()))
                .toList();

        return new ConceptDTO(
                node.getId(),
                node.getDisplayName(),
                node.getNormalizedName(),
                node.getType(),
                importance,
                mentionCount,
                documentCount,
                node.getCreatedAt(),
                pages,
                documents,
                snippets,
                media,
                related,
                aliasItems
        );
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
