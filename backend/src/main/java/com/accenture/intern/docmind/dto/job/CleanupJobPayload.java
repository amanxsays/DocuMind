package com.accenture.intern.docmind.dto.job;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CleanupJobPayload {
    private Long attachmentId;
    private String cloudinaryPublicId;
    private String cloudinaryResourceType;
    private List<String> vectorIds;
}
