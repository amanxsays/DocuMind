package com.accenture.intern.docmind.entity.knowledge;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

/**
 * Records which source document (Attachment) a KnowledgeNode appears in.
 * Powers the "Mentioned in 3 documents" section of the Concept Explorer drawer.
 *
 * References attachments.attachment_id (stable PK) — NOT the file name or URL.
 * Display name is fetched via JOIN on attachments.file_name.
 * If a file is renamed later, the drawer automatically shows the correct name.
 *
 * attachment_id may be null for Wikipedia ingestions that don't create an Attachment row.
 * In that case, session_id alone identifies the source.
 */
@Entity
@Table(
    name = "knowledge_documents",
    indexes = {
        @Index(name = "idx_kd_node",       columnList = "node_id"),
        @Index(name = "idx_kd_attachment",  columnList = "attachment_id")
    },
    uniqueConstraints = @UniqueConstraint(name = "uq_kd_node_attachment", columnNames = {"node_id", "attachment_id"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class KnowledgeDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(updatable = false, nullable = false)
    private UUID id;

    @Column(name = "node_id", nullable = false)
    private UUID nodeId;

    /**
     * FK to attachments.attachment_id.
     * Nullable for Wikipedia/URL-based ingestions where no Attachment row is created.
     */
    @Column(name = "attachment_id")
    private Long attachmentId;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    /**
     * Fallback display name used when attachment_id is null (e.g. Wikipedia article title).
     * For file uploads, prefer joining on attachments.file_name.
     */
    @Column(name = "source_name", columnDefinition = "text")
    private String sourceName;
}
