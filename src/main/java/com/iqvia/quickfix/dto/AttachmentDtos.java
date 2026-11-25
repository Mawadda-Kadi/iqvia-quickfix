package com.iqvia.quickfix.dto;

import java.time.LocalDateTime;

public class AttachmentDtos {

    public record AttachmentResponse(
            Long id,
            String fileName,
            String contentType,
            Long fileSize,
            Long uploadedById,
            String uploadedByUsername,
            LocalDateTime uploadedAt
    ) {}
}
