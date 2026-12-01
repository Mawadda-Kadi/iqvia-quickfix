package com.iqvia.quickfix.dto;

import com.iqvia.quickfix.entity.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

public class TicketDtos {

    public record CreateTicketRequest(
            @NotBlank String title,
            String description,
            @NotNull Category category,
            @NotNull Priority priority
    ) {}

    public record UpdateTicketRequest(
            @NotBlank String title,
            String description,
            @NotNull Category category,
            @NotNull Priority priority,
            @NotNull TicketStatus status,
            @NotNull Set<@NotNull @Positive Long> assignedSupportIds,
            @NotNull Set<@NotNull @Positive Long> attachmentIdsToDelete
    ) {}

    public record TicketResponse(
            Long id,
            String title,
            String description,
            Category category,
            Priority priority,
            TicketStatus status,
            Long creatorId,
            String creatorUsername,
            List<AssignedSupportResponse> assignedSupports,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {}

    public record AssignedSupportResponse(
            Long id,
            String username
    ) {}
}
