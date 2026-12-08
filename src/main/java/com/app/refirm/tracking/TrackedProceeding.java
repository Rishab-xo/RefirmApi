package com.app.refirm.tracking;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.*;
import java.util.*;

@Entity
@Table(name="tracked_proceedings", indexes=@Index(name="idx_proceeding_owner",columnList="owner"))
public class TrackedProceeding {
    @Id @GeneratedValue(strategy=GenerationType.UUID)
    public UUID id;
    @JsonIgnore @Column(nullable=false)
    public String owner;
    public UUID workspaceId;
    @Version public Long version;
    public Instant updatedAt;
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition="jsonb", nullable=false)
    public Particulars details;
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition="jsonb", nullable=false)
    public List<Change> history = new ArrayList<>();
    @JdbcTypeCode(SqlTypes.JSON) @Column(columnDefinition="jsonb", nullable=false)
    public List<Deadline> deadlines = new ArrayList<>();

    public enum Listing { UNVERIFIED, DAILY, SUPPLEMENTARY }
    public enum DeadlineKind { COURT_DIRECTION, STATUTORY, INTERNAL }
    public record Particulars(String title, String courtName, String caseNumber, String cnrNumber,
            LocalDate nextHearingDate, String stage, String hall, String item, Listing listing,
            String source, String advocate, boolean prepared) {
        public Particulars {
            title = clean(title);
            courtName = clean(courtName);
            caseNumber = clean(caseNumber);
            cnrNumber = clean(cnrNumber);
            stage = clean(stage);
            hall = clean(hall);
            item = clean(item);
            source = clean(source);
            advocate = clean(advocate);
        }
        private static String clean(String value) { return value == null ? "" : value.trim(); }
    }
    public record Change(Instant at, String description, LocalDate previousDate, LocalDate nextDate, String source) {}
    public record Deadline(UUID id, String title, LocalDate due, DeadlineKind kind, boolean done) {}
}
