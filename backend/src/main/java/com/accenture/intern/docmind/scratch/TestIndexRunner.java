package com.accenture.intern.docmind.scratch;

import com.accenture.intern.docmind.aiservices.knowledge.KnowledgeIndexService;
import com.accenture.intern.docmind.entity.DocumentChunk;
import com.accenture.intern.docmind.repository.DocumentChunkRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
public class TestIndexRunner implements CommandLineRunner {

    @Autowired
    private KnowledgeIndexService knowledgeIndexService;

    @Autowired
    private DocumentChunkRepository chunkRepo;

    @Override
    public void run(String... args) throws Exception {
        System.out.println("=== TEST INDEX RUNNER FIRED ===");
        try {
            List<DocumentChunk> allChunks = chunkRepo.findAll();
            List<DocumentChunk> chunks = allChunks.stream()
                .filter(c -> Long.valueOf(32L).equals(c.getSessionId()))
                .collect(Collectors.toList());
                
            if (!chunks.isEmpty()) {
                System.out.println("Found " + chunks.size() + " chunks for session 32. Indexing...");
                knowledgeIndexService.indexDocument(chunks, 32L, null, "Neymar Jr");
                System.out.println("=== TEST INDEX SUCCESS ===");
            } else {
                System.out.println("No chunks found for session 32.");
            }
        } catch (Exception e) {
            System.out.println("=== TEST INDEX FAILED ===");
            e.printStackTrace();
            try {
                java.nio.file.Files.writeString(java.nio.file.Paths.get("error.log"), e.toString() + "\n" + java.util.Arrays.toString(e.getStackTrace()));
            } catch (Exception ex) {}
        }
    }
}
