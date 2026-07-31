package com.accenture.intern.docmind.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "docmind.retrieval")
public class RetrievalProperties {

    private double primaryThreshold = 0.42;
    private double sessionThreshold = 0.35;

    /** Number of anchor candidates to retrieve and group before sectionPath expansion. */
    private int contiguousAnchorK = 5;

    /**
     * Soft character budget for expanded sections. Exceeding this logs a warning but does NOT
     * truncate — the full section is returned and the LLM handles it. ~37k tokens at 4 chars/token.
     */
    private int contiguousMaxChars = 150_000;

    /**
     * Minimum aggregate score for the winning sectionPath group. If no section exceeds this,
     * CONTIGUOUS falls back to RANKED_RETRIEVAL to avoid expanding the wrong chapter.
     */
    private double contiguousMinConfidence = 0.65;

    public double getPrimaryThreshold() { return primaryThreshold; }
    public void setPrimaryThreshold(double primaryThreshold) { this.primaryThreshold = primaryThreshold; }

    public double getSessionThreshold() { return sessionThreshold; }
    public void setSessionThreshold(double sessionThreshold) { this.sessionThreshold = sessionThreshold; }

    public int getContiguousAnchorK() { return contiguousAnchorK; }
    public void setContiguousAnchorK(int contiguousAnchorK) { this.contiguousAnchorK = contiguousAnchorK; }

    public int getContiguousMaxChars() { return contiguousMaxChars; }
    public void setContiguousMaxChars(int contiguousMaxChars) { this.contiguousMaxChars = contiguousMaxChars; }

    public double getContiguousMinConfidence() { return contiguousMinConfidence; }
    public void setContiguousMinConfidence(double contiguousMinConfidence) { this.contiguousMinConfidence = contiguousMinConfidence; }

    /** Maximum number of candidates to pass to the ONNX cross-encoder. */
    private int maxRerankCandidates = 30;

    public int getMaxRerankCandidates() { return maxRerankCandidates; }
    public void setMaxRerankCandidates(int maxRerankCandidates) { this.maxRerankCandidates = maxRerankCandidates; }

    // --- Evidence Fusion & Visual Retrieval Properties ---

    private int visualCandidatePoolSize = 50;
    public int getVisualCandidatePoolSize() { return visualCandidatePoolSize; }
    public void setVisualCandidatePoolSize(int visualCandidatePoolSize) { this.visualCandidatePoolSize = visualCandidatePoolSize; }

    private EvidenceFusionWeights evidenceFusion = new EvidenceFusionWeights();
    public EvidenceFusionWeights getEvidenceFusion() { return evidenceFusion; }
    public void setEvidenceFusion(EvidenceFusionWeights evidenceFusion) { this.evidenceFusion = evidenceFusion; }

    public static class EvidenceFusionWeights {
        private double semanticWeight = 0.60;
        private double documentWeight = 0.25;
        private double sectionWeight = 0.15;
        private double minSemanticScore = 0.05;

        private java.util.Map<String, Double> classificationPenalties = new java.util.HashMap<>();

        public EvidenceFusionWeights() {
            classificationPenalties.put("LOGO", 0.20);
            classificationPenalties.put("COVER", 0.25);
            classificationPenalties.put("PHOTO", 0.15);
            classificationPenalties.put("TABLE", 0.05);
            classificationPenalties.put("SCREENSHOT", 0.08);
            classificationPenalties.put("DIAGRAM", 0.00);
            classificationPenalties.put("FLOWCHART", 0.00);
        }

        public double getSemanticWeight() { return semanticWeight; }
        public void setSemanticWeight(double semanticWeight) { this.semanticWeight = semanticWeight; }

        public double getDocumentWeight() { return documentWeight; }
        public void setDocumentWeight(double documentWeight) { this.documentWeight = documentWeight; }

        public double getSectionWeight() { return sectionWeight; }
        public void setSectionWeight(double sectionWeight) { this.sectionWeight = sectionWeight; }

        public double getMinSemanticScore() { return minSemanticScore; }
        public void setMinSemanticScore(double minSemanticScore) { this.minSemanticScore = minSemanticScore; }

        public java.util.Map<String, Double> getClassificationPenalties() { return classificationPenalties; }
        public void setClassificationPenalties(java.util.Map<String, Double> classificationPenalties) { this.classificationPenalties = classificationPenalties; }
    }
}
