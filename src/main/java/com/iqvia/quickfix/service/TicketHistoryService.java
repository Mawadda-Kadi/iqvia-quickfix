package com.iqvia.quickfix.service;

import com.iqvia.quickfix.dto.TicketHistoryDtos;
import com.iqvia.quickfix.entity.Ticket;
import com.iqvia.quickfix.entity.TicketHistory;
import com.iqvia.quickfix.entity.TicketHistoryAction;
import com.iqvia.quickfix.entity.User;
import com.iqvia.quickfix.repository.TicketHistoryRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class TicketHistoryService {

    private final TicketHistoryRepository ticketHistoryRepository;

    public TicketHistoryService(
            TicketHistoryRepository ticketHistoryRepository
    ) {
        this.ticketHistoryRepository = ticketHistoryRepository;
    }


    // ------------------ Create History Entry ------------------

    public void record(
            Ticket ticket,
            User changedBy,
            TicketHistoryAction action,
            String oldValue,
            String newValue
    ) {

        TicketHistory history = new TicketHistory();

        history.setTicket(ticket);
        history.setChangedBy(changedBy);
        history.setAction(action);
        history.setOldValue(oldValue);
        history.setNewValue(newValue);

        ticketHistoryRepository.save(history);
    }


    // ------------------ Get Ticket History ------------------

    public List<TicketHistoryDtos.TicketHistoryResponse>
    getHistory(Long ticketId) {

        return ticketHistoryRepository
                .findByTicketIdOrderByCreatedAtAsc(ticketId)
                .stream()
                .map(this::toResponse)
                .toList();
    }


    // ------------------ Mapping ------------------

    private TicketHistoryDtos.TicketHistoryResponse toResponse(
            TicketHistory history
    ) {

        User changedBy = history.getChangedBy();

        return new TicketHistoryDtos.TicketHistoryResponse(
                history.getId(),
                history.getAction(),
                history.getOldValue(),
                history.getNewValue(),

                changedBy != null
                        ? changedBy.getId()
                        : null,

                changedBy != null
                        ? changedBy.getUsername()
                        : "System",

                history.getCreatedAt()
        );
    }
}
