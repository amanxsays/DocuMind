package com.accenture.intern.docmind.dto.chat;

public record VisualEvidence(
    String semanticId,
    String stableId,
    String imageUrl,
    String thumbnailUrl,
    String caption,
    String previousContext,
    String nextContext,
    double score,
    String sourceDocument,
    String sectionPath,
    Integer page,
    String heading,
    String retrievalReason,
    String type
) {
    public String retrievalText() {
        StringBuilder sb = new StringBuilder();
        if (previousContext != null && !previousContext.isEmpty()) sb.append(previousContext).append("\n");
        if (caption != null && !caption.isEmpty()) sb.append(caption).append("\n");
        if (nextContext != null && !nextContext.isEmpty()) sb.append(nextContext);
        return sb.toString().trim();
    }
}
