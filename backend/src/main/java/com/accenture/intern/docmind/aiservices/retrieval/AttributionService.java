package com.accenture.intern.docmind.aiservices.retrieval;

import com.accenture.intern.docmind.dto.chat.VisualEvidence;
import com.accenture.intern.docmind.dto.retrieval.RetrievalCandidate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.ArrayList;

@Slf4j
@Service
public class AttributionService {

    private final RerankService rerankService;
    private final ObjectMapper objectMapper;
    
    /**
     * Minimum cross-encoder score required to attribute an image to a paragraph.
     * Any image scoring below this is not shown for that paragraph.
     */
    @Value("${docmind.attribution.cross-encoder-threshold:0.55}")
    private double crossEncoderThreshold;

    /**
     * Maximum number of images to attribute per paragraph.
     */
    @Value("${docmind.attribution.max-images-per-paragraph:4}")
    private int maxImagesPerParagraph;

    public AttributionService(RerankService rerankService, ObjectMapper objectMapper) {
        this.rerankService = rerankService;
        this.objectMapper = objectMapper;
    }

    /**
     * Deterministic image attribution using the local ONNX cross-encoder.
     * <p>
     * For each paragraph in the generated answer, scores every candidate image
     * caption against the paragraph text. All images exceeding the threshold
     * are attributed (up to maxImagesPerParagraph), sorted by score descending.
     * If no image exceeds the threshold, no image is shown — and that's correct.
     * <p>
     * Cost: ₹0 (local inference only, no API calls).
     */
    public String attributeImages(String generatedAnswer, List<RetrievalCandidate> textCandidates, List<VisualEvidence> visualCandidates) {
        if (visualCandidates == null || visualCandidates.isEmpty()) {
            return "{\"type\":\"evidence_attribution\",\"version\":1,\"payload\":{\"paragraphs\":[]}}";
        }

        long startTime = System.currentTimeMillis();

        String[] paragraphs = generatedAnswer.split("\\n\\s*\\n");
        List<String> validParagraphs = new ArrayList<>();
        for (String p : paragraphs) {
            if (!p.trim().isEmpty()) {
                validParagraphs.add(p.trim());
            }
        }
        
        List<String> imageCaptions = new ArrayList<>();
        for (VisualEvidence ve : visualCandidates) {
            imageCaptions.add(ve.caption() != null ? ve.caption() : "");
        }

        ObjectNode rootNode = objectMapper.createObjectNode();
        rootNode.put("type", "evidence_attribution");
        rootNode.put("version", 1);
        ObjectNode payloadNode = rootNode.putObject("payload");
        ArrayNode paragraphsNode = payloadNode.putArray("paragraphs");

        int totalAttributed = 0;
        int skippedParagraphs = 0;

        for (int pIdx = 0; pIdx < validParagraphs.size(); pIdx++) {
            String paragraph = validParagraphs.get(pIdx);
            double[] scores = rerankService.scorePairs(paragraph, imageCaptions);
            
            // Collect all images that exceed the threshold, sorted by score descending
            List<int[]> qualifying = new ArrayList<>(); // [index, score*1000 for sorting]
            for (int i = 0; i < scores.length; i++) {
                if (scores[i] >= crossEncoderThreshold) {
                    qualifying.add(new int[]{i, (int)(scores[i] * 100000)});
                }
            }
            qualifying.sort((a, b) -> Integer.compare(b[1], a[1])); // highest first

            ObjectNode pNode = paragraphsNode.addObject();
            pNode.put("id", pIdx + 1);
            ObjectNode evidenceNode = pNode.putObject("evidence");
            ArrayNode imagesNode = evidenceNode.putArray("images");
            
            int attachedCount = 0;
            for (int q = 0; q < Math.min(qualifying.size(), maxImagesPerParagraph); q++) {
                int imgIdx = qualifying.get(q)[0];
                double score = scores[imgIdx];
                
                ObjectNode imgNode = imagesNode.addObject();
                imgNode.put("id", visualCandidates.get(imgIdx).stableId());
                imgNode.put("score", score);
                imgNode.put("source", "cross_encoder");
                attachedCount++;
                
                log.debug("Attribution: Paragraph {} → Image '{}' (score: {})", 
                    pIdx + 1, visualCandidates.get(imgIdx).stableId(), String.format("%.3f", score));
            }
            
            if (attachedCount > 0) {
                totalAttributed++;
            } else {
                skippedParagraphs++;
            }
        }

        long elapsed = System.currentTimeMillis() - startTime;
        log.info("Attribution Summary: {} paragraphs | {} with images | {} without | threshold: {} | max/paragraph: {} | {}ms (cross-encoder only, ₹0 API cost)",
                validParagraphs.size(), totalAttributed, skippedParagraphs, crossEncoderThreshold, maxImagesPerParagraph, elapsed);

        try {
            return objectMapper.writeValueAsString(rootNode);
        } catch (Exception e) {
            log.error("Failed to serialize attribution", e);
            return "{\"type\":\"evidence_attribution\",\"version\":1,\"payload\":{\"paragraphs\":[]}}";
        }
    }
}
