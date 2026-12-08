package com.app.refirm.workspace.service;

import com.app.refirm.workspace.controller.dto.ContextNoteDTO;
import com.app.refirm.workspace.controller.dto.CreateContextNoteRequest;
import com.app.refirm.workspace.controller.dto.UpdateContextNoteRequest;
import com.app.refirm.workspace.domain.ContextNoteCategory;
import com.app.refirm.workspace.entity.WorkspaceContextNote;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Manages private tactical/verbal advocate context notes on a workspace.
 * Completely decoupled from {@code fact_ledger} and AI document re-extraction.
 */
@Service
public class WorkspaceContextNoteService {

    private final WorkspaceContextNoteRepository noteRepository;
    private final LegalWorkspaceRepository workspaceRepository;

    public WorkspaceContextNoteService(
            WorkspaceContextNoteRepository noteRepository,
            LegalWorkspaceRepository workspaceRepository
    ) {
        this.noteRepository = noteRepository;
        this.workspaceRepository = workspaceRepository;
    }

    @Transactional(readOnly = true)
    public List<ContextNoteDTO> listNotes(UUID workspaceId, String clerkUserId) {
        requireOwnedWorkspace(workspaceId, clerkUserId);
        return noteRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId)
                .stream()
                .map(ContextNoteDTO::from)
                .toList();
    }

    @Transactional
    public ContextNoteDTO createNote(UUID workspaceId, String clerkUserId, CreateContextNoteRequest request) {
        requireOwnedWorkspace(workspaceId, clerkUserId);
        if (request == null || request.content() == null || request.content().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Context note content cannot be blank");
        }

        Instant now = Instant.now();
        WorkspaceContextNote note = new WorkspaceContextNote();
        note.setNoteId(UUID.randomUUID());
        note.setWorkspaceId(workspaceId);
        note.setClerkUserId(clerkUserId);
        note.setCategory(request.category() != null ? request.category() : ContextNoteCategory.GENERAL);
        note.setContent(request.content().trim());
        note.setPinnedToDrafting(request.pinnedToDrafting() != null ? request.pinnedToDrafting() : true);
        note.setCreatedAt(now);
        note.setUpdatedAt(now);

        return ContextNoteDTO.from(noteRepository.save(note));
    }

    @Transactional
    public ContextNoteDTO updateNote(UUID workspaceId, UUID noteId, String clerkUserId, UpdateContextNoteRequest request) {
        requireOwnedWorkspace(workspaceId, clerkUserId);
        WorkspaceContextNote note = noteRepository
                .findByNoteIdAndWorkspaceIdAndClerkUserId(noteId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Context note not found: " + noteId));

        if (request != null) {
            if (request.category() != null) {
                note.setCategory(request.category());
            }
            if (request.content() != null) {
                if (request.content().isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Context note content cannot be blank");
                }
                note.setContent(request.content().trim());
            }
            if (request.pinnedToDrafting() != null) {
                note.setPinnedToDrafting(request.pinnedToDrafting());
            }
        }
        note.setUpdatedAt(Instant.now());
        return ContextNoteDTO.from(noteRepository.save(note));
    }

    @Transactional
    public void deleteNote(UUID workspaceId, UUID noteId, String clerkUserId) {
        requireOwnedWorkspace(workspaceId, clerkUserId);
        WorkspaceContextNote note = noteRepository
                .findByNoteIdAndWorkspaceIdAndClerkUserId(noteId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Context note not found: " + noteId));
        noteRepository.delete(note);
    }

    private void requireOwnedWorkspace(UUID workspaceId, String clerkUserId) {
        if (workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId);
        }
    }
}
