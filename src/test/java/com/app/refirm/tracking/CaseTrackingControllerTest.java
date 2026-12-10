package com.app.refirm.tracking;

import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.app.refirm.tracking.TrackedProceeding.*;

class CaseTrackingControllerTest {
    private final TrackedProceedingRepository cases = mock(TrackedProceedingRepository.class);
    private final CaseTrackingController api = new CaseTrackingController(cases,
            mock(LegalWorkspaceRepository.class), mock(WorkspaceDocumentRepository.class));
    private Particulars details(LocalDate date, Listing type, String source) {
        return new Particulars("Suit A","Court A","42",null,date,null,null,null,type,source,null,false);
    }
    @Test void dailyListingRequiresSourceAndDate() {
        assertThrows(ResponseStatusException.class, () -> api.create(() -> "owner",
                new CaseTrackingController.Save(null,null,details(LocalDate.now(),Listing.DAILY," "))));
        verifyNoInteractions(cases);
    }
    @Test void revisedDateKeepsBothDatesAndDeadline() {
        var record = new TrackedProceeding();
        record.id=UUID.randomUUID(); record.version=2L;
        LocalDate date=LocalDate.of(2026,12,7);
        record.details=details(date,Listing.DAILY,"Court list 7 December");
        record.deadlines.add(new Deadline(UUID.randomUUID(),"File reply",date,DeadlineKind.COURT_DIRECTION,false));
        when(cases.findByIdAndOwner(record.id,"owner")).thenReturn(Optional.of(record));
        api.update(() -> "owner",record.id,new CaseTrackingController.Save(null,2L,details(date.plusDays(3),Listing.UNVERIFIED,"")));
        assertEquals(date,record.history.get(0).previousDate());
        assertEquals(date.plusDays(3),record.history.get(0).nextDate());
        assertEquals(date,record.deadlines.get(0).due());
        assertThrows(ResponseStatusException.class,()->api.update(() -> "owner",record.id,
                new CaseTrackingController.Save(null,1L,record.details)));
    }
}
