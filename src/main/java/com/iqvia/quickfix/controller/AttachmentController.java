package com.iqvia.quickfix.controller;

import com.iqvia.quickfix.dto.AttachmentDtos;
import com.iqvia.quickfix.entity.Attachment;
import com.iqvia.quickfix.service.AttachmentService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;


@RestController
@RequestMapping("/api/tickets/{ticketId}/attachments")
public class AttachmentController {

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @GetMapping
    public List<AttachmentDtos.AttachmentResponse> findAttachmentsByTicketId(
            @PathVariable Long ticketId
    ) {
        return attachmentService.findAttachmentsByTicketId(ticketId);
    }


    @GetMapping("/{id}")
    public ResponseEntity<byte[]> downloadAttachment(
            @PathVariable Long ticketId,
            @PathVariable Long id
    ) {
        Attachment attachment = attachmentService.getAttachmentById(id);

        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + attachment.getFileName() + "\""
                )
                .contentType(MediaType.parseMediaType(attachment.getContentType()))
                .body(attachment.getData());
    }

    @PostMapping
    public AttachmentDtos.AttachmentResponse createAttachment(
            @RequestParam("file") MultipartFile file,
            @PathVariable Long ticketId,
            Authentication authentication
    ) {
        return attachmentService.createAttachment(file, authentication.getName(), ticketId);
    }

    @DeleteMapping("/{id}")
    public void deleteAttachment(
            @PathVariable Long ticketId,
            @PathVariable Long id,
            Authentication authentication
    ) {
        attachmentService.deleteAttachment(id, authentication.getName());
    }
}
