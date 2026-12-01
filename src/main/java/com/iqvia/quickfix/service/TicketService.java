package com.iqvia.quickfix.service;

import com.iqvia.quickfix.dto.TicketDtos;
import com.iqvia.quickfix.entity.*;
import com.iqvia.quickfix.exception.InvalidSupportUserException;
import com.iqvia.quickfix.exception.InvalidTicketStatusException;
import com.iqvia.quickfix.exception.TicketNotFoundException;
import com.iqvia.quickfix.repository.AttachmentRepository;
import com.iqvia.quickfix.repository.TicketRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.transaction.annotation.Transactional;
import com.iqvia.quickfix.exception.AttachmentNotFoundException;
import com.iqvia.quickfix.exception.FileStorageException;
import com.iqvia.quickfix.exception.InvalidAttachmentException;

import java.util.List;
import java.util.Objects;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

@Service
public class TicketService {

    private final TicketRepository ticketRepository;
    private final UserService userService;
    private final MailService mailService;
    private final TicketHistoryService ticketHistoryService;
    private final AttachmentRepository attachmentRepository;

    public TicketService(
            TicketRepository ticketRepository,
            UserService userService,
            MailService mailService,
            TicketHistoryService ticketHistoryService,
            AttachmentRepository attachmentRepository
    ) {
        this.ticketRepository = ticketRepository;
        this.userService = userService;
        this.mailService = mailService;
        this.ticketHistoryService = ticketHistoryService;
        this.attachmentRepository = attachmentRepository;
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

    @Transactional
    public TicketDtos.TicketResponse updateTicket(
            Long ticketId,
            TicketDtos.UpdateTicketRequest request,
            List<MultipartFile> files,
            String currentUsername
    ) {

        Ticket ticket = getTicketEntityById(ticketId);

        User currentUser = userService.getUserEntityByUsername(currentUsername);


        //  Permission

        if (currentUser.getRole() == Role.USER && !ticket.getCreator().getId().equals(currentUser.getId())) {
            throw new AccessDeniedException("Kein Zugriff auf dieses Ticket.");
        }

        // Old values

        String oldTitle = ticket.getTitle();
        String oldDescription = ticket.getDescription();
        Category oldCategory = ticket.getCategory();
        Priority oldPriority = ticket.getPriority();
        TicketStatus oldStatus = ticket.getStatus();

        Set<User> oldSupports = new HashSet<>(ticket.getAssignedSupports());
        Set<Long> oldSupportIds = new HashSet<>();

        for (User support : oldSupports) {
            oldSupportIds.add(support.getId());
        }

        Set<Long> removedSupportIds = new HashSet<>(oldSupportIds);

        removedSupportIds.removeAll(request.assignedSupportIds());

        if (currentUser.getRole() == Role.SUPPORT) {

            boolean removesAnotherSupport = removedSupportIds.stream().anyMatch(id -> !id.equals(currentUser.getId()));

            if (removesAnotherSupport) {
                throw new AccessDeniedException("Support-Mitarbeiter dürfen nur ihre eigene Zuweisung entfernen.");
            }
        }




        //  Requested Supports

        Set<User> newSupports = new HashSet<>();

        for (Long supportId : request.assignedSupportIds()) {

            User support = userService.getUserEntityById(supportId);

            if (support.getRole() != Role.SUPPORT || !support.isEnabled()) {
                throw new InvalidSupportUserException(
                        "Der Benutzer " + support.getUsername() + " ist kein aktiver Support-Mitarbeiter.");
            }

            newSupports.add(support);
        }


        //  USER restrictions

        if (currentUser.getRole() == Role.USER) {

            if (oldStatus != request.status()) {
                throw new AccessDeniedException("Benutzer dürfen den Ticketstatus nicht ändern.");
            }

            if (!oldSupportIds.equals(request.assignedSupportIds())) {
                throw new AccessDeniedException("Benutzer dürfen keine Support-Zuweisungen ändern.");
            }
        }


        // Validate Status

        validateStatusTransition(oldStatus, request.status());

        if (request.status() == TicketStatus.IN_PROGRESS && newSupports.isEmpty()) {
            throw new InvalidSupportUserException("Ein Ticket in Bearbeitung muss mindestens einem Support-Mitarbeiter zugewiesen sein.");
        }

        if (request.status() == TicketStatus.OPEN && !newSupports.isEmpty()) {
            throw new InvalidSupportUserException("Ein offenes Ticket darf noch keinem Support-Mitarbeiter zugewiesen sein.");
        }


        //  Detect changes

        String newTitle = request.title().trim();

        boolean titleChanged = !Objects.equals(oldTitle, newTitle);
        boolean descriptionChanged = !Objects.equals(oldDescription, request.description());
        boolean categoryChanged = oldCategory != request.category();
        boolean priorityChanged = oldPriority != request.priority();
        boolean statusChanged = oldStatus != request.status();
        boolean supportsChanged = !oldSupportIds.equals(request.assignedSupportIds());
        boolean attachmentsDeleted = !request.attachmentIdsToDelete().isEmpty();
        boolean attachmentsAdded = files != null && !files.isEmpty();

        boolean hasChanges =
                titleChanged
                        || descriptionChanged
                        || categoryChanged
                        || priorityChanged
                        || statusChanged
                        || supportsChanged
                        || attachmentsDeleted
                        || attachmentsAdded;


        // Nothing changed
        if (!hasChanges) {
            return toTicketResponse(ticket);
        }


        // ---------------- Update Ticket ----------------

        ticket.setTitle(newTitle);
        ticket.setDescription(request.description());
        ticket.setCategory(request.category());
        ticket.setPriority(request.priority());
        ticket.setStatus(request.status());

        ticket.getAssignedSupports().clear();
        ticket.getAssignedSupports().addAll(newSupports);


        Ticket savedTicket = ticketRepository.save(ticket);


        //  Basic field history

        if (titleChanged) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.TITLE_CHANGED,
                    oldTitle,
                    savedTicket.getTitle()
            );
        }


        if (descriptionChanged) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.DESCRIPTION_CHANGED,
                    oldDescription,
                    savedTicket.getDescription()
            );
        }


        if (categoryChanged) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.CATEGORY_CHANGED,
                    oldCategory.name(),
                    savedTicket.getCategory().name()
            );
        }


        if (priorityChanged) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.PRIORITY_CHANGED,
                    oldPriority.name(),
                    savedTicket.getPriority().name()
            );
        }


        // Status History

        if (statusChanged) {

            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.STATUS_CHANGED,
                    oldStatus.name(),
                    savedTicket.getStatus().name()
            );
        }


        //  Support History

        for (User oldSupport : oldSupports) {

            if (!request.assignedSupportIds().contains(oldSupport.getId())) {

                ticketHistoryService.record(
                        savedTicket,
                        currentUser,
                        TicketHistoryAction.SUPPORT_REMOVED,
                        oldSupport.getUsername(),
                        null
                );
            }
        }


        for (User newSupport : newSupports) {

            if (!oldSupportIds.contains(newSupport.getId())) {

                ticketHistoryService.record(
                        savedTicket,
                        currentUser,
                        TicketHistoryAction.SUPPORT_ASSIGNED,
                        null,
                        newSupport.getUsername()
                );
            }
        }


        //  Delete Attachments

        for (Long attachmentId : request.attachmentIdsToDelete()) {

            Attachment attachment = attachmentRepository.findById(attachmentId).orElseThrow(
                                    () -> new AttachmentNotFoundException(attachmentId));

            // Important:
            // attachment must belong to THIS ticket
            if (!attachment.getTicket().getId().equals(ticketId)) {
                throw new AccessDeniedException("Der Anhang gehört nicht zu diesem Ticket.");
            }


            boolean isAdmin = currentUser.getRole() == Role.ADMIN;

            boolean isUploader = attachment.getUploadedBy().getId().equals(currentUser.getId());


            if (!isAdmin && !isUploader) {
                throw new AccessDeniedException("Sie dürfen diesen Anhang nicht löschen.");
            }


            String fileName = attachment.getFileName();


            attachmentRepository.delete(attachment);


            ticketHistoryService.record(
                    savedTicket,
                    currentUser,
                    TicketHistoryAction.ATTACHMENT_REMOVED,
                    fileName,
                    null
            );
        }


        //  Add Attachments

        if (files != null && !files.isEmpty()) {

            boolean isAdmin = currentUser.getRole() == Role.ADMIN;
            boolean isCreator = ticket.getCreator().getId().equals(currentUser.getId());
            boolean isAssignedSupport = newSupports.stream().anyMatch(support -> support.getId().equals(currentUser.getId()));

            if (!isAdmin && !isCreator && !isAssignedSupport) {
                throw new AccessDeniedException("Sie dürfen keine Anhänge zu diesem Ticket hinzufügen.");
            }

            for (MultipartFile file : files) {

                if (file.isEmpty()) {
                    throw new InvalidAttachmentException("Die Datei darf nicht leer sein.");
                }


                long maxFileSize = 5 * 1024 * 1024;

                if (file.getSize() > maxFileSize) {
                    throw new InvalidAttachmentException("Die Datei ist zu groß.");
                }


                String contentType = file.getContentType();


                if (contentType == null || !(
                                contentType.equals("image/jpeg")
                                        || contentType.equals("image/png")
                                        || contentType.equals("image/gif")
                                        || contentType.equals("image/webp")
                )) {
                    throw new InvalidAttachmentException("Nur Bilddateien sind erlaubt.");
                }


                byte[] data;

                try {
                    data = file.getBytes();

                } catch (IOException e) {

                    throw new FileStorageException(e);
                }


                Attachment attachment = new Attachment();
                attachment.setFileName(file.getOriginalFilename());
                attachment.setContentType(contentType);
                attachment.setFileSize(file.getSize());
                attachment.setData(data);
                attachment.setUploadedBy(currentUser);
                attachment.setTicket(savedTicket);

                Attachment savedAttachment = attachmentRepository.save(attachment);


                ticketHistoryService.record(
                        savedTicket,
                        currentUser,
                        TicketHistoryAction.ATTACHMENT_ADDED,
                        null,
                        savedAttachment.getFileName()
                );
            }
        }


        // Update Email

        mailService.sendTicketUpdateMail(
                savedTicket.getCreator().getEmail(),
                "Ticket wurde aktualisiert",
                "Ihr Ticket \""
                        + savedTicket.getTitle()
                        + "\" wurde aktualisiert."
        );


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

    private void validateStatusTransition(TicketStatus oldStatus, TicketStatus newStatus) {

        // Status did not change
        if (oldStatus == newStatus) {
            return;
        }


        boolean allowed =
                switch (oldStatus) {

                    case OPEN ->
                            newStatus == TicketStatus.IN_PROGRESS;

                    case IN_PROGRESS ->
                            newStatus == TicketStatus.OPEN || newStatus == TicketStatus.RESOLVED;

                    case RESOLVED ->
                            newStatus == TicketStatus.OPEN || newStatus == TicketStatus.CLOSED;

                    case CLOSED ->
                            false;
                };


        if (!allowed) {
            throw new InvalidTicketStatusException("Ungültiger Statuswechsel: " + oldStatus + " → " + newStatus);
        }
    }
}
