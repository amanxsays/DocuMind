package com.accenture.intern.docmind.dto.knowledge;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The single response object returned by the Concept Explorer API.
 * Frontend consumes this directly — it never needs to know about the schema.
 *
 * Importance is computed here (not stored), so the formula can change freely.
 */
public record ConceptDTO(
        UUID   nodeId,
        String displayName,
        String normalizedName,
        String type,

        /** mention_count × 0.5 + document_count × 3.0 + co_occurrence_sum × 0.2 */
        double importance,

        int    mentionCount,
        int    documentCount,

        LocalDateTime createdAt,

        /** Sorted list of page numbers where this concept appears */
        List<Integer>         pages,

        /** Source document names (from attachments or fallback source_name) */
        List<String>          documents,

        /** Representative snippet first, then other mentions */
        List<Snippet>         snippets,

        /** Media linked by proximity */
        List<MediaItem>       media,

        /** Related concepts ordered by computed weight descending */
        List<RelatedConcept>  related,

        /** Aliases with their source */
        List<AliasItem>       aliases
) {
    public record Snippet(
            String  text,
            Integer page,
            boolean isRepresentative
    ) {}

    public record MediaItem(
            String mediaUrl,
            String thumbnailUrl,
            String mediaType,
            String caption
    ) {}

    public record RelatedConcept(
            String name,
            double weight
    ) {}

    public record AliasItem(
            String alias,
            String source
    ) {}
}
