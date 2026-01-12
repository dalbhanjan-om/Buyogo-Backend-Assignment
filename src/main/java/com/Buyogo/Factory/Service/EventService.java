package com.Buyogo.Factory.Service;

import com.Buyogo.Factory.Dtos.*;
import com.Buyogo.Factory.Model.Event;
import com.Buyogo.Factory.Repository.EventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;

@Service
@RequiredArgsConstructor
@Slf4j
public class EventService {

    private static final long MAX_DURATION_MS = 6 * 60 * 60 * 1000L; // 6 hours
    private static final int MAX_FUTURE_MINUTES = 15;
    private static final double HEALTHY_DEFECT_RATE_THRESHOLD = 2.0;

    private final EventRepository eventRepository;
    
    // Simple read/write lock to keep ingestion thread-safe without over-complicating things
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    @Transactional
    public BatchResponseDto processBatch(List<EventRequestDto> events) {
        lock.writeLock().lock();
        try {
            BatchCounters counters = new BatchCounters();
            List<RejectionDto> rejections = new ArrayList<>();
            Instant now = Instant.now();

            for (EventRequestDto eventDto : events) {
                String rejectionReason = validateEvent(eventDto, now);
                if (rejectionReason != null) {
                    counters.rejected++;
                    rejections.add(new RejectionDto(eventDto.getEventId(), rejectionReason));
                    continue;
                }

                processSingleEvent(eventDto, now, counters);
            }

            return BatchResponseDto.builder()
                    .accepted(counters.accepted)
                    .deduped(counters.deduped)
                    .updated(counters.updated)
                    .rejected(counters.rejected)
                    .rejections(rejections)
                    .build();
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Transactional(readOnly = true)
    public StatsResponseDto getStats(String machineId, Instant start, Instant end) {
        lock.readLock().lock();
        try {
            long eventsCount = eventRepository.countByMachineIdAndTimeRange(machineId, start, end);
            
            Long defectsSum = eventRepository.sumDefectsByMachineIdAndTimeRange(machineId, start, end);
            long defectsCount = defectsSum != null ? defectsSum : 0L;

            // Calculate window duration in hours
            long windowSeconds = ChronoUnit.SECONDS.between(start, end);
            double windowHours = windowSeconds / 3600.0;
            
            double avgDefectRate = windowHours > 0 ? defectsCount / windowHours : 0.0;
            
            String status = avgDefectRate < HEALTHY_DEFECT_RATE_THRESHOLD ? "Healthy" : "Warning";

            return StatsResponseDto.builder()
                    .machineId(machineId)
                    .start(start)
                    .end(end)
                    .eventsCount(eventsCount)
                    .defectsCount(defectsCount)
                    .avgDefectRate(Math.round(avgDefectRate * 100.0) / 100.0) // Round to 2 decimals
                    .status(status)
                    .build();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Transactional(readOnly = true)
    public List<TopDefectLineDto> getTopDefectLines(String factoryId, Instant from, Instant to, int limit) {
        lock.readLock().lock();
        try {
            List<Object[]> results = eventRepository.findTopDefectLines(factoryId, from, to);
            
            List<TopDefectLineDto> topLines = new ArrayList<>();
            int count = 0;
            
            for (Object[] row : results) {
                if (count >= limit) break;
                
                String lineId = (String) row[0];
                Long totalDefects = ((Number) row[1]).longValue();
                Long eventCount = ((Number) row[2]).longValue();
                
                double defectsPercent = eventCount > 0 
                    ? (totalDefects * 100.0 / eventCount) 
                    : 0.0;
                
                topLines.add(TopDefectLineDto.builder()
                        .lineId(lineId)
                        .totalDefects(totalDefects)
                        .eventCount(eventCount)
                        .defectsPercent(Math.round(defectsPercent * 100.0) / 100.0) // Round to 2 decimals
                        .build());
                
                count++;
            }
            
            return topLines;
        } finally {
            lock.readLock().unlock();
        }
    }

    private String validateEvent(EventRequestDto event, Instant now) {
        if (event.getDurationMs() == null || event.getDurationMs() < 0 || event.getDurationMs() > MAX_DURATION_MS) {
            return "INVALID_DURATION";
        }
        if (event.getEventTime() == null) {
            return "INVALID_EVENT_TIME";
        }

        Instant maxFutureTime = now.plus(MAX_FUTURE_MINUTES, ChronoUnit.MINUTES);
        if (event.getEventTime().isAfter(maxFutureTime)) {
            return "FUTURE_EVENT_TIME";
        }

        if (event.getEventId() == null || event.getEventId().isEmpty() ||
            event.getMachineId() == null || event.getMachineId().isEmpty() ||
            event.getDefectCount() == null) {
            return "MISSING_REQUIRED_FIELD";
        }
        return null; // valid
    }

    private void processSingleEvent(EventRequestDto eventDto, Instant now, BatchCounters counters) {
        String payloadHash = calculatePayloadHash(eventDto);
        Optional<Event> existingEvent = eventRepository.findByEventId(eventDto.getEventId());

        if (existingEvent.isEmpty()) {
            createEvent(eventDto, payloadHash, now);
            counters.accepted++;
            return;
        }

        Event existing = existingEvent.get();

        if (existing.getPayloadHash().equals(payloadHash)) {
            counters.deduped++;
            return;
        }

        if (shouldUpdate(eventDto, existing, now)) {
            updateEvent(existing, eventDto, payloadHash, now);
            counters.updated++;
        } else {
            counters.deduped++; // treat as ignored older update
        }
    }

    /**
     * Decide if an incoming event should replace the stored one.
     * Only updates when the incoming receivedTime is newer than the stored receivedTime.
     * If the client does not send receivedTime, we treat the incoming request as the newest.
     */
    private boolean shouldUpdate(EventRequestDto incoming, Event existing, Instant now) {
        Instant incomingReceived = incoming.getReceivedTime() != null ? incoming.getReceivedTime() : now;
        return incomingReceived.isAfter(existing.getReceivedTime());
    }

    private String calculatePayloadHash(EventRequestDto event) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String payload = String.format("%s|%s|%s|%d|%d",
                    event.getEventId(),
                    event.getEventTime(),
                    event.getMachineId(),
                    event.getDurationMs(),
                    event.getDefectCount());
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(hash);
        } catch (NoSuchAlgorithmException e) {
            log.error("Error calculating hash", e);
            return event.getEventId() + event.getEventTime().toString();
        }
    }

    private String bytesToHex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte b : bytes) {
            result.append(String.format("%02x", b));
        }
        return result.toString();
    }

    private void createEvent(EventRequestDto eventDto, String payloadHash, Instant now) {
        Event event = Event.builder()
                .eventId(eventDto.getEventId())
                .eventTime(eventDto.getEventTime())
                .receivedTime(now) // Set by service, ignore request value
                .machineId(eventDto.getMachineId())
                .durationMs(eventDto.getDurationMs())
                .defectCount(eventDto.getDefectCount())
                .payloadHash(payloadHash)
                .factoryId(extractFactoryId(eventDto.getMachineId()))
                .lineId(extractLineId(eventDto.getMachineId()))
                .build();
        
        eventRepository.save(event);
    }

    private void updateEvent(Event existing, EventRequestDto eventDto, String payloadHash, Instant now) {
        existing.setEventTime(eventDto.getEventTime());
        existing.setReceivedTime(now);
        existing.setMachineId(eventDto.getMachineId());
        existing.setDurationMs(eventDto.getDurationMs());
        existing.setDefectCount(eventDto.getDefectCount());
        existing.setPayloadHash(payloadHash);
        existing.setFactoryId(extractFactoryId(eventDto.getMachineId()));
        existing.setLineId(extractLineId(eventDto.getMachineId()));
        
        eventRepository.save(existing);
    }

    // Extract factory ID from machineId (e.g., "M-001" -> "F01" or custom logic)
    private String extractFactoryId(String machineId) {
        // Simple extraction: assume format like "M-001" or "F01-M-001"
        if (machineId.contains("-")) {
            String[] parts = machineId.split("-");
            if (parts.length >= 2 && parts[0].startsWith("F")) {
                return parts[0];
            }
        }
        // Default factory if not specified
        return "F01";
    }

    // Extract line ID from machineId (e.g., "M-001" -> "L01" or custom logic)
    private String extractLineId(String machineId) {
        // Simple extraction: assume format like "M-001" or "F01-L01-M-001"
        if (machineId.contains("-")) {
            String[] parts = machineId.split("-");
            if (parts.length >= 3 && parts[1].startsWith("L")) {
                return parts[1];
            } else if (parts.length >= 2) {
                // Default line based on machine number
                return "L" + String.format("%02d", Math.abs(machineId.hashCode() % 10));
            }
        }
        // Default line if not specified
        return "L01";
    }

    /**
     * Small holder to keep counter updates readable inside the loop.
     */
    private static class BatchCounters {
        int accepted;
        int deduped;
        int updated;
        int rejected;
    }
}

