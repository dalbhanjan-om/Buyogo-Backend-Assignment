package com.Buyogo.Factory.Model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "events", indexes = {
    @Index(name = "idx_event_id", columnList = "eventId"),
    @Index(name = "idx_machine_time", columnList = "machineId, eventTime"),
    @Index(name = "idx_event_time", columnList = "eventTime")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Event {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = false, length = 100)
    private String eventId;

    @Column(nullable = false)
    private Instant eventTime;

    @Column(nullable = false)
    private Instant receivedTime;

    @Column(nullable = false, length = 100)
    private String machineId;

    @Column(nullable = false)
    private Long durationMs;

    @Column(nullable = false)
    private Integer defectCount;

    // Payload hash for deduplication comparison
    @Column(nullable = false, length = 64)
    private String payloadHash;

    // Factory/Line ID extracted from machineId (e.g., M-001 -> F01, L01)
    @Column(length = 50)
    private String factoryId;

    @Column(length = 50)
    private String lineId;
}

