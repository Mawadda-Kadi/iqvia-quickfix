package com.iqvia.quickfix.controller;

import com.iqvia.quickfix.dto.TicketHistoryDtos;
import com.iqvia.quickfix.service.TicketHistoryService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/tickets/{ticketId}/history")
public class TicketHistoryController {

    private final TicketHistoryService ticketHistoryService;

    public TicketHistoryController(
            TicketHistoryService ticketHistoryService
    ) {
        this.ticketHistoryService = ticketHistoryService;
    }


    @GetMapping
    public List<TicketHistoryDtos.TicketHistoryResponse>
    getHistory(
            @PathVariable Long ticketId
    ) {

        return ticketHistoryService.getHistory(ticketId);
    }
}