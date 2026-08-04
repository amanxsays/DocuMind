package com.accenture.intern.docmind.aiservices.understanding;

import java.util.List;

public record SemanticChunkMetadata(
        List<String> entities,
        List<String> topics,
        List<String> objects,
        List<String> technologies,
        List<String> relationships
) {
}
