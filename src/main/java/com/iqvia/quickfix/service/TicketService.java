package com.iqvia.quickfix.service;

import com.iqvia.quickfix.dto.TicketDtos;
import com.iqvia.quickfix.entity.*;
import com.iqvia.quickfix.exception.InvalidSupportUserException;
import com.iqvia.quickfix.exception.InvalidTicketStatusException;
import com.iqvia.quickfix.exception.TicketNotFoundException;
import com.iqvia.quickfix.repository.TicketRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

@Service
public class TicketService {

    private final TicketRepository ticketRepository;
    private final UserService userService;
    private final MailService mailService;
    private final TicketHistoryService ticketHistoryService;

    public TicketService(
            TicketRepository ticketRepository,
            UserService userService,
            MailService mailService,
            TicketHistoryService ticketHistoryService
    ) {
        this.ticketRepository = ticketRepository;
        this.userService = userService;
        this.mailService = mailService;
        this.ticketHistoryService = ticketHistoryService;
    }

    // ----------- Find All Tickets --------

    public List<TicketDtos.TicketResponse> findAllTickets() {
        List<Ticket> tickets = ticketRepository.findAllByOrderByCreatedAtAsc();
        return tickets.stream()     // geht die Tickets einzeln durch
                .map(this::toTicketResponse)    // wandelt jedes Ticket um
                .toList();      // sammelt die umgewandelten Objekte in einer neuen Liste
    }

    // ----------- Find All User's Tickets --------

    public List<TicketDtos.TicketResponse> findTicketsForUser(Long userId) {
        List<Ticket> tickets =
                ticketRepository.findByCreatorIdOrderByCreatedAtDesc(userId);

        return tickets.stream()
                .map(this::toTicketResponse)
                .toList();
    }

    // ----------- Get User's Ticket --------

    public TicketDtos.TicketResponse getTicketForUser(
            Long ticketId,
            String username
    ) {
        Ticket ticket = getTicketEntityById(ticketId);
        User user = userService.getUserEntityByUsername(username);

        if (user.getRole() == Role.USER
                && !ticket.getCreator().getId().equals(user.getId())) {
            throw new AccessDeniedException("Kein Zugriff auf dieses Ticket.");
        }

        return toTicketResponse(ticket);
    }

    // ------------ Get The Ticket By ID --------

    public TicketDtos.TicketResponse getTicketById(Long id) {
        Ticket ticket = getTicketEntityById(id);
        return toTicketResponse(ticket);
    }

    // ---------- Create Ticket --------

    public TicketDtos.TicketResponse createTicket(
            TicketDtos.CreateTicketRequest request,
            String username
    ) {
        User creator = userService.getUserEntityByUsername(username);

        Ticket ticket = new Ticket();
        ticket.setTitle(request.title());
        ticket.setDescription(request.description());
        ticket.setCategory(request.category());
        ticket.setPriority(request.priority());
        ticket.setStatus(TicketStatus.OPEN);
        ticket.setCreator(creator);

        Ticket savedTicket = ticketRepository.save(ticket);

        mailService.sendTicketUpdateMail(
                savedTicket.getCreator().getEmail(),
                "Ticket wurde erstellt",
                "Ihr Ticket \"" + savedTicket.getTitle() + "\" wurde erfolgreich erstellt und hat den Status OPEN."
        );

        ticketHistoryService.record(
                savedTicket,
                creator,
                TicketHistoryAction.TICKET_CREATED,
                null,
                null
        );

        return toTicketResponse(savedTicket);
    }

    // ---------- Update Ticket --------

    public TicketDtos.TicketResponse updateTicket(
            Long ticketId,
            TicketDtos.UpdateTicketRequest request,
            String currentUsername
    ) {
        Ticket ticket = getTicketEntityById(ticketId);
        User currentUser = userService.getUserEntityByUsername(currentUsername);

        if (currentUser.getRole() == Role.USER
                && !ticket.getCreator().getId().equals(currentUser.getId())) {
            throw new AccessDeniedException("Kein Zugriff auf dieses Ticket.");
        }

        // Alte Werte merken
        String oldTitle = ticket.getTitle();
        String oldDescription = ticket.getDescription();
        Category oldCategory = ticket.getCategory();
        Priority oldPriority = ticket.getPriority();

        // Neue Werte setzen
        ticket.setTitle(request.title());
        ticket.setDescription(request.description());
        ticket.setCategory(request.category());
        ticket.setPriority(request.priority());

        Ticket savedTicket = ticketRepository.save(ticket);

        mailService.sendTicketUpdateMail(
                savedTicket.getCreator().getEmail(),
                "Ticket wurde aktualisiert",
                "Ihr Ticket \"" + savedTicket.getTitle() + "\" wurde aktualisiert."
        );

        // Titel
        if (!Objects.equals(
                oldTitle,
                savedTicket.getTitle()
        )) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.TITLE_CHANGED,
                    oldTitle,
                    savedTicket.getTitle()
            );
        }


        // Beschreibung
        if (!Objects.equals(
                oldDescription,
                savedTicket.getDescription()
        )) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.DESCRIPTION_CHANGED,
                    oldDescription,
                    savedTicket.getDescription()
            );
        }


        // Kategorie
        if (oldCategory != savedTicket.getCategory()) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.CATEGORY_CHANGED,
                    oldCategory.name(),
                    savedTicket.getCategory().name()
            );
        }


        // Priorität
        if (oldPriority != savedTicket.getPriority()) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.PRIORITY_CHANGED,
                    oldPriority.name(),
                    savedTicket.getPriority().name()
            );
        }

        return toTicketResponse(savedTicket);
    }

    // --------- Assign Support --------

    public TicketDtos.TicketResponse assignSupport(
            Long ticketId,
            Long assignedSupportId,
            String currentUsername
    ) {

        Ticket ticket = getTicketEntityById(ticketId);

        User supportUser = userService.getUserEntityById(assignedSupportId);
        User currentUser = userService.getUserEntityByUsername(currentUsername);

        if (supportUser.getRole() != Role.SUPPORT) {
            throw new InvalidSupportUserException(
                    "Der ausgewählte Benutzer ist kein Support-Mitarbeiter."
            );
        }

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new InvalidTicketStatusException(
                    "Ein geschlossenes Ticket kann nicht mehr zugewiesen werden."
            );
        }

        ticket.getAssignedSupports().add(supportUser);

        TicketStatus oldStatus = ticket.getStatus();

        boolean added = ticket.getAssignedSupports().add(supportUser);

        if (oldStatus == TicketStatus.OPEN) {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
        }

        Ticket savedTicket = ticketRepository.save(ticket);

        // Support wurde wirklich neu hinzugefügt
        if (added) {
            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.SUPPORT_ASSIGNED,
                    null,
                    supportUser.getUsername()
            );
        }

        // OPEN -> IN_PROGRESS automatisch
        if (oldStatus != savedTicket.getStatus()) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.STATUS_CHANGED,
                    oldStatus.name(),
                    savedTicket.getStatus().name()
            );
        }

        return toTicketResponse(savedTicket);
    }

    // --------- Remove Support --------

    public TicketDtos.TicketResponse removeSupport(
            Long ticketId,
            Long supportUserId,
            String currentUsername
    ) {

        Ticket ticket = getTicketEntityById(ticketId);

        User currentUser = userService.getUserEntityByUsername(currentUsername);

        User supportToRemove = userService.getUserEntityById(supportUserId);

        boolean isAdmin = currentUser.getRole() == Role.ADMIN;

        boolean isRemovingSelf = currentUser.getId().equals(supportToRemove.getId());

        if (!isAdmin && !isRemovingSelf) {
            throw new AccessDeniedException("Sie dürfen nur Ihre eigene Support-Zuweisung entfernen.");
        }

        TicketStatus oldStatus = ticket.getStatus();

        boolean removed = ticket.getAssignedSupports().removeIf(user -> user.getId().equals(supportUserId));

        if (!removed) {
            throw new InvalidSupportUserException("Dieser Support-Mitarbeiter ist dem Ticket nicht zugewiesen.");
        }

        if (ticket.getAssignedSupports().isEmpty() && ticket.getStatus() == TicketStatus.IN_PROGRESS)
            {ticket.setStatus(TicketStatus.OPEN);
        }

        Ticket savedTicket = ticketRepository.save(ticket);

        ticketHistoryService.record(
                savedTicket,
                currentUser,
                TicketHistoryAction.SUPPORT_REMOVED,
                supportToRemove.getUsername(),
                null
        );

        if (oldStatus != savedTicket.getStatus()) {
            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.STATUS_CHANGED,
                    oldStatus.name(),
                    savedTicket.getStatus().name()
            );
        }

        return toTicketResponse(savedTicket);
    }

    // ---------- Resolve Ticket --------

    public TicketDtos.TicketResponse resolveTicket(Long id, String currentUsername) {

        Ticket ticket = getTicketEntityById(id);

        if (ticket.getStatus() != TicketStatus.IN_PROGRESS) {
            throw new InvalidTicketStatusException(
                    "Nur Tickets mit dem Status IN_PROGRESS können als gelöst markiert werden."
            );
        }

        TicketStatus oldStatus = ticket.getStatus();
        ticket.setStatus(TicketStatus.RESOLVED);
        Ticket savedTicket = ticketRepository.save(ticket);

        User currentUser = userService.getUserEntityByUsername(currentUsername);

        mailService.sendTicketUpdateMail(
                savedTicket.getCreator().getEmail(),
                "Ticket wurde als gelöst markiert",
                "Ihr Ticket \"" + savedTicket.getTitle() + "\" wurde vom Support als gelöst markiert."
        );

        ticketHistoryService.record(
                savedTicket,
                currentUser,
                TicketHistoryAction.STATUS_CHANGED,
                oldStatus.name(),
                savedTicket.getStatus().name()
        );

        return toTicketResponse(savedTicket);
    }

    // ----------- Reopen Ticket --------

    public TicketDtos.TicketResponse reopenTicket(Long ticketId, String currentUsername) {

        Ticket ticket = getTicketEntityById(ticketId);

        if (
                ticket.getStatus() != TicketStatus.RESOLVED &&
                        ticket.getStatus() != TicketStatus.IN_PROGRESS
        ) {
            throw new InvalidTicketStatusException(
                    "Das Ticket kann nicht wieder geöffnet werden."
            );
        }

        TicketStatus oldStatus = ticket.getStatus();
        ticket.setStatus(TicketStatus.OPEN);
        ticket.getAssignedSupports().clear();
        Ticket savedTicket = ticketRepository.save(ticket);

        User currentUser = userService.getUserEntityByUsername(currentUsername);

        mailService.sendTicketUpdateMail(
                savedTicket.getCreator().getEmail(),
                "Ticket wurde wieder geöffnet",
                "Ihr Ticket \"" + savedTicket.getTitle() + "\" wurde vom Support wieder geöffnet."
        );

        ticketHistoryService.record(
                savedTicket,
                currentUser,
                TicketHistoryAction.STATUS_CHANGED,
                oldStatus.name(),
                TicketStatus.OPEN.name()
        );

        return toTicketResponse(savedTicket);
    }

    // ----------- Close Ticket --------

    public TicketDtos.TicketResponse closeTicket(Long id, String currentUsername) {
        Ticket ticket = getTicketEntityById(id);

        if (ticket.getStatus() != TicketStatus.RESOLVED) {
            throw new InvalidTicketStatusException(
                    "Nur gelöste Tickets können geschlossen werden."
            );
        }

        TicketStatus oldStatus = ticket.getStatus();
        ticket.setStatus(TicketStatus.CLOSED);
        Ticket savedTicket = ticketRepository.save(ticket);

        User currentUser = userService.getUserEntityByUsername(currentUsername);

        mailService.sendTicketUpdateMail(
                savedTicket.getCreator().getEmail(),
                "Ticket wurde geschlossen",
                "Ihr Ticket \"" + savedTicket.getTitle() + "\" wurde geschlossen."
        );

        ticketHistoryService.record(
                savedTicket,
                currentUser,
                TicketHistoryAction.STATUS_CHANGED,
                oldStatus.name(),
                TicketStatus.CLOSED.name()
        );

        return toTicketResponse(savedTicket);
    }

    // ------------ Die hilfsmethoden --------------

    // Sucht ein Ticket anhand der ID und gibt die Ticket-Entity zurück
    public Ticket getTicketEntityById(Long id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> new TicketNotFoundException(id));
    }

    // Erhält eine Ticket-Entity und gibt ein TicketResponse-DTO zurück.
    private TicketDtos.TicketResponse toTicketResponse(Ticket ticket) {

        List<TicketDtos.AssignedSupportResponse> assignedSupports =
                ticket.getAssignedSupports()
                        .stream()
                        .map(user -> new TicketDtos.AssignedSupportResponse(
                                user.getId(),
                                user.getUsername()
                        ))
                        .toList();

        return new TicketDtos.TicketResponse(
                ticket.getId(),
                ticket.getTitle(),
                ticket.getDescription(),
                ticket.getCategory(),
                ticket.getPriority(),
                ticket.getStatus(),
                ticket.getCreator().getId(),
                ticket.getCreator().getUsername(),
                assignedSupports,
                ticket.getCreatedAt(),
                ticket.getUpdatedAt()
        );
    }
}
