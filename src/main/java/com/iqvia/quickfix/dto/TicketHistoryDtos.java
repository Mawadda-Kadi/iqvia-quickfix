package com.iqvia.quickfix.dto;

import com.iqvia.quickfix.entity.TicketHistoryAction;
import java.time.LocalDateTime;

public class TicketHistoryDtos {

    public record TicketHistoryResponse(
            Long id,
            TicketHistoryAction action,
            String oldValue,
            String newValue,
            Long changedById,
            String changedByUsername,
            LocalDateTime createdAt
    ) {}
}
