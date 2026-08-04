package com.accenture.intern.docmind.controller;

import com.accenture.intern.docmind.aiservices.knowledge.ConceptExplorerService;
import com.accenture.intern.docmind.dto.knowledge.ConceptDTO;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Legacy endpoint path kept for frontend compatibility.
 * Now backed by the deterministic Knowledge Index — no LLM calls.
 *
 * @deprecated Use /api/knowledge/{sessionId}/concept instead.
 */
@RestController
@RequestMapping("/api/chat/sessions/{sessionId}/concepts")
public class ConceptController {

    private final ConceptExplorerService conceptExplorerService;

    public ConceptController(ConceptExplorerService conceptExplorerService) {
        this.conceptExplorerService = conceptExplorerService;
    }

    @GetMapping
    public ResponseEntity<ConceptDTO> getConceptDetails(
            @PathVariable Long sessionId,
            @RequestParam String id) {
        return conceptExplorerService.findConcept(sessionId, id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Definition endpoint removed — no LLM definitions anymore. */
    @GetMapping("/definition")
    public ResponseEntity<Void> getConceptDefinition(
            @PathVariable Long sessionId,
            @RequestParam String id) {
        return ResponseEntity.noContent().build();
    }
}
