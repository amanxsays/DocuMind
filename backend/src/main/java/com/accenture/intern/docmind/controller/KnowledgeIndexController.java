package com.accenture.intern.docmind.controller;

import com.accenture.intern.docmind.aiservices.knowledge.ConceptExplorerService;
import com.accenture.intern.docmind.aiservices.knowledge.KnowledgeIndexService;
import com.accenture.intern.docmind.dto.knowledge.ConceptDTO;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST API for the Knowledge Index / Concept Explorer.
 *
 * GET  /api/knowledge/{sessionId}/concept?name=Dependency+Injection
 *   → ConceptDTO (fully populated from Knowledge Index)
 *
 * GET  /api/knowledge/{sessionId}/concepts/names
 *   → List<String> of all concept display names (for streaming highlight regex)
 *
 * POST /api/knowledge/{sessionId}/reindex
 *   → Triggers a full reindex of all document_chunks for the session.
 *     Fire-and-forget: returns 202 immediately, runs synchronously in a background thread.
 */
@RestController
@RequestMapping("/api/knowledge/{sessionId}")
public class KnowledgeIndexController {

    private final ConceptExplorerService conceptExplorerService;
    private final KnowledgeIndexService  knowledgeIndexService;

    public KnowledgeIndexController(ConceptExplorerService conceptExplorerService,
                                    KnowledgeIndexService knowledgeIndexService) {
        this.conceptExplorerService = conceptExplorerService;
        this.knowledgeIndexService  = knowledgeIndexService;
    }

    /**
     * Returns all data for a single concept: mentions, pages, documents,
     * snippets, media, related concepts, aliases.
     *
     * No LLM call. Pure Postgres. Instant.
     */
    @GetMapping("/concept")
    public ResponseEntity<ConceptDTO> getConcept(
            @PathVariable Long sessionId,
            @RequestParam String name) {
        return conceptExplorerService.findConcept(sessionId, name)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * Returns all concept display names for the session, ordered by mention count.
     * Used by the frontend streaming layer to build the concept highlight regex.
     */
    @GetMapping("/concepts/names")
    public ResponseEntity<List<String>> getConceptNames(@PathVariable Long sessionId) {
        return ResponseEntity.ok(conceptExplorerService.getConceptNames(sessionId));
    }

    /**
     * Triggers a full reindex of all document_chunks for this session.
     * Clears stale knowledge data and rebuilds from scratch.
     * Returns 202 Accepted immediately; runs in a background thread.
     */
    @PostMapping("/reindex")
    public ResponseEntity<Map<String, String>> reindex(@PathVariable Long sessionId) {
        Thread.ofVirtual().start(() -> knowledgeIndexService.reindexSession(sessionId));
        return ResponseEntity.accepted()
                .body(Map.of("status", "reindexing started", "sessionId", String.valueOf(sessionId)));
    }
}
