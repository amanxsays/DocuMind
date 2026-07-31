package com.accenture.intern.docmind.aiservices.retrieval;

import com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate;
import java.util.List;

public interface EvidenceRanker {
    /**
     * Ranks multimodal evidence (images, tables, etc.) by combining their raw semantic scores
     * with structural cohesion signals relative to the retrieved text context.
     * 
     * @param textCandidates The final curated text chunks that will form the primary context.
     * @param visualCandidates A raw pool of semantic visual candidates retrieved from Pinecone.
     * @return A highly curated, ranked, and thresholded list of visual candidates.
     */
    List<RetrievalCandidate> rank(List<RetrievalCandidate> textCandidates, List<RetrievalCandidate> visualCandidates);
}
