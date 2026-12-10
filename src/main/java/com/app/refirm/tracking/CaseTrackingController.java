package com.app.refirm.tracking;

import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.domain.WorkspaceMode;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.security.Principal;
import java.time.*;
import java.util.*;
import static org.springframework.http.HttpStatus.*;
import static com.app.refirm.tracking.TrackedProceeding.*;

@RestController
@RequestMapping({"/case-tracking","/api/v1.0/case-tracking"})
@Transactional
public class CaseTrackingController {
    private final TrackedProceedingRepository cases;
    private final LegalWorkspaceRepository matters;
    private final com.app.refirm.workspace.repository.WorkspaceDocumentRepository documents;
    public CaseTrackingController(TrackedProceedingRepository cases, LegalWorkspaceRepository matters, com.app.refirm.workspace.repository.WorkspaceDocumentRepository documents) {
        this.documents = documents;
        this.cases = cases; this.matters = matters;
    }

    public record Save(UUID workspaceId, Long version, Particulars details) {}
    public record AddDeadline(String title, LocalDate due, DeadlineKind kind) {}
    public record Completion(boolean done) {}

    @GetMapping @Transactional(readOnly=true)
    public List<TrackedProceeding> list(Principal user) {
        return cases.findByOwnerOrderByUpdatedAtDesc(user.getName());
    }
    @GetMapping("/orders") @Transactional(readOnly=true)
    public List<com.app.refirm.workspace.repository.WorkspaceDocumentRepository.OrderUpload> orders(Principal user) {
        return documents.findByClerkUserIdAndDocumentTypeOrderByCreatedAtDesc(user.getName(),
                com.app.refirm.workspace.domain.DocumentType.IMPUGNED_ORDER);
    }
    @PostMapping @ResponseStatus(CREATED)
    public TrackedProceeding create(Principal user, @RequestBody Save input) {
        var record = new TrackedProceeding();
        record.owner = user.getName();
        if (input.workspaceId()!=null) {
            var matter = matters.findByWorkspaceIdAndClerkUserId(input.workspaceId(),record.owner)
                    .filter(w -> !w.isTemporary() && w.getMode()==WorkspaceMode.CASE_PROJECT)
                    .orElseThrow(() -> new ResponseStatusException(NOT_FOUND,"Matter unavailable"));
            record.workspaceId = matter.getWorkspaceId();
        }
        return save(record,input.details());
    }
    @PutMapping("/{id}")
    public TrackedProceeding update(Principal user, @PathVariable UUID id, @RequestBody Save input) {
        var record = owned(id,user);
        if (!Objects.equals(record.version,input.version())) throw new ResponseStatusException(CONFLICT,"Case changed. Refresh before editing.");
        return save(record,input.details());
    }
    private TrackedProceeding save(TrackedProceeding record, Particulars next) {
        if(next==null || blank(next.title()) || next.listing()==null)
            throw new ResponseStatusException(BAD_REQUEST,"Case title and listing status required");
        if(next.listing()!=Listing.UNVERIFIED && (next.nextHearingDate()==null || blank(next.source())))
            throw new ResponseStatusException(BAD_REQUEST,"A published listing needs a date and a source reference");
        var prev=record.details;
        if(next.equals(prev)) return record;
        String description=prev==null?"Tracking started":
                !Objects.equals(prev.nextHearingDate(),next.nextHearingDate())?"Hearing date changed":
                prev.listing()!=next.listing() || !Objects.equals(prev.hall(),next.hall()) || !Objects.equals(prev.item(),next.item())?"Listing details changed":
                prev.prepared()!=next.prepared()?"Preparation status changed":"Case details updated";
        record.updatedAt=Instant.now();
        record.history.add(new Change(record.updatedAt,description,prev==null?null:prev.nextHearingDate(),next.nextHearingDate(),next.source()));
        record.details=next;
        return cases.saveAndFlush(record);
    }
    private static boolean blank(String value){return value==null || value.isBlank();}
    private TrackedProceeding owned(UUID id,Principal user){
        return cases.findByIdAndOwner(id,user.getName()).orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    @PostMapping("/{id}/deadlines")
    public TrackedProceeding add(Principal user,@PathVariable UUID id,@RequestBody AddDeadline input){
        if(blank(input.title())||input.due()==null||input.kind()==null) throw new ResponseStatusException(BAD_REQUEST,"Deadline, date and type required");
        var record=owned(id,user);
        record.deadlines.add(new Deadline(UUID.randomUUID(),input.title().trim(),input.due(),input.kind(),false));
        record.updatedAt=Instant.now();
        return cases.saveAndFlush(record);
    }
    @PutMapping("/{id}/deadlines/{deadlineId}")
    public TrackedProceeding complete(Principal user,@PathVariable UUID id,@PathVariable UUID deadlineId,@RequestBody Completion input){
        var record=owned(id,user);
        for(int i=0;i<record.deadlines.size();i++){
            var d=record.deadlines.get(i);
            if(d.id().equals(deadlineId)){
                record.deadlines.set(i,new Deadline(d.id(),d.title(),d.due(),d.kind(),input.done()));
                record.updatedAt=Instant.now();
                return cases.saveAndFlush(record);
            }
        }
        throw new ResponseStatusException(NOT_FOUND);
    }
}
