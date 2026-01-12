package com.Buyogo.Factory.Service;

import com.Buyogo.Factory.Dtos.*;
import com.Buyogo.Factory.Model.Event;
import com.Buyogo.Factory.Repository.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.time.temporal.ChronoUnit;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:testdb",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class EventServiceTest {

    @Autowired
    private EventRepository eventRepository;

    private EventService eventService;

    @BeforeEach
    void setUp() {
        eventService = new EventService(eventRepository);
    }

    @Test
    void testIdenticalDuplicateEventId_Deduped() {
        // Test 1: Identical duplicate eventId → deduped
        Instant now = Instant.now();
        EventRequestDto event1 = createValidEvent("E-1", "M-001", now, 1000L, 0);
        EventRequestDto event2 = createValidEvent("E-1", "M-001", now, 1000L, 0); // Identical

        List<EventRequestDto> events = List.of(event1, event2);
        BatchResponseDto response = eventService.processBatch(events);

        assertEquals(1, response.getAccepted());
        assertEquals(1, response.getDeduped());
        assertEquals(0, response.getUpdated());
        assertEquals(0, response.getRejected());
        assertEquals(1, eventRepository.count());
    }

    @Test
    void testDifferentPayloadNewerReceivedTime_UpdateHappens() {
        // Test 2: Different payload + newer receivedTime → update happens
        Instant now = Instant.now();
        EventRequestDto event1 = createValidEvent("E-1", "M-001", now, 1000L, 0);
        
        // Process first event
        eventService.processBatch(List.of(event1));
        
        // Process same eventId with different payload and newer receivedTime
        Instant later = now.plusSeconds(10);
        EventRequestDto event2 = createValidEvent("E-1", "M-001", later, 2000L, 1);
        event2.setReceivedTime(later);

        BatchResponseDto response = eventService.processBatch(List.of(event2));

        assertEquals(0, response.getAccepted());
        assertEquals(0, response.getDeduped());
        assertEquals(1, response.getUpdated());
        assertEquals(0, response.getRejected());
        
        Event updated = eventRepository.findByEventId("E-1").orElseThrow();
        assertEquals(2000L, updated.getDurationMs());
        assertEquals(1, updated.getDefectCount());
    }

    @Test
    void testDifferentPayloadOlderReceivedTime_Ignored() {
        // Test 3: Different payload + older receivedTime → ignored
        Instant now = Instant.now();
        EventRequestDto event1 = createValidEvent("E-1", "M-001", now, 1000L, 0);
        event1.setReceivedTime(now);
        
        // Process first event
        eventService.processBatch(List.of(event1));
        
        // Process same eventId with different payload but older receivedTime
        Instant earlier = now.minusSeconds(10);
        EventRequestDto event2 = createValidEvent("E-1", "M-001", earlier, 2000L, 1);
        event2.setReceivedTime(earlier);

        BatchResponseDto response = eventService.processBatch(List.of(event2));

        assertEquals(0, response.getAccepted());
        assertEquals(1, response.getDeduped()); // Should be deduped/ignored
        assertEquals(0, response.getUpdated());
        assertEquals(0, response.getRejected());
        
        Event original = eventRepository.findByEventId("E-1").orElseThrow();
        assertEquals(1000L, original.getDurationMs()); // Should remain unchanged
    }

    @Test
    void testInvalidDuration_Rejected() {
        // Test 4: Invalid duration rejected
        Instant now = Instant.now();
        
        // Test negative duration
        EventRequestDto event1 = createValidEvent("E-1", "M-001", now, -100L, 0);
        
        // Test duration > 6 hours
        EventRequestDto event2 = createValidEvent("E-2", "M-001", now, 7 * 60 * 60 * 1000L, 0);

        List<EventRequestDto> events = List.of(event1, event2);
        BatchResponseDto response = eventService.processBatch(events);

        assertEquals(0, response.getAccepted());
        assertEquals(2, response.getRejected());
        assertTrue(response.getRejections().stream()
                .allMatch(r -> r.getReason().equals("INVALID_DURATION")));
    }

    @Test
    void testFutureEventTime_Rejected() {
        // Test 5: Future eventTime rejected (> 15 minutes)
        Instant now = Instant.now();
        Instant futureTime = now.plus(20, ChronoUnit.MINUTES); // 20 minutes in future
        
        EventRequestDto event = createValidEvent("E-1", "M-001", futureTime, 1000L, 0);

        BatchResponseDto response = eventService.processBatch(List.of(event));

        assertEquals(0, response.getAccepted());
        assertEquals(1, response.getRejected());
        assertEquals("FUTURE_EVENT_TIME", response.getRejections().get(0).getReason());
    }

    @Test
    void testDefectCountMinusOne_IgnoredInDefectTotals() {
        // Test 6: DefectCount = -1 ignored in defect totals
        Instant now = Instant.now();
        Instant start = now.minus(1, ChronoUnit.HOURS);
        Instant end = now;

        // Create events with defectCount = -1 (unknown) and valid defects
        EventRequestDto event1 = createValidEvent("E-1", "M-001", now.minus(30, ChronoUnit.MINUTES), 1000L, -1);
        EventRequestDto event2 = createValidEvent("E-2", "M-001", now.minus(20, ChronoUnit.MINUTES), 1000L, 5);
        EventRequestDto event3 = createValidEvent("E-3", "M-001", now.minus(10, ChronoUnit.MINUTES), 1000L, -1);
        EventRequestDto event4 = createValidEvent("E-4", "M-001", now.minus(5, ChronoUnit.MINUTES), 1000L, 3);

        eventService.processBatch(List.of(event1, event2, event3, event4));

        StatsResponseDto stats = eventService.getStats("M-001", start, end);

        assertEquals(4, stats.getEventsCount()); // All events counted
        assertEquals(8, stats.getDefectsCount()); // Only 5 + 3, -1 values ignored
    }

    @Test
    void testStartEndBoundary_InclusiveExclusive() {
        // Test 7: start/end boundary correctness (inclusive/exclusive)
        Instant now = Instant.now();
        Instant start = now.minus(2, ChronoUnit.HOURS);
        Instant end = now.minus(1, ChronoUnit.HOURS);

        // Event at start boundary (should be included)
        EventRequestDto event1 = createValidEvent("E-1", "M-001", start, 1000L, 0);
        
        // Event just before end (should be included)
        EventRequestDto event2 = createValidEvent("E-2", "M-001", end.minusSeconds(1), 1000L, 0);
        
        // Event at end boundary (should be excluded)
        EventRequestDto event3 = createValidEvent("E-3", "M-001", end, 1000L, 0);
        
        // Event after end (should be excluded)
        EventRequestDto event4 = createValidEvent("E-4", "M-001", end.plusSeconds(1), 1000L, 0);

        eventService.processBatch(List.of(event1, event2, event3, event4));

        StatsResponseDto stats = eventService.getStats("M-001", start, end);

        assertEquals(2, stats.getEventsCount()); // Only E-1 and E-2
    }

    @Test
    void testThreadSafety_ConcurrentIngestion() throws InterruptedException {
        // Test 8: Thread-safety test: concurrent ingestion doesn't corrupt counts
        int threadCount = 10;
        int eventsPerThread = 50;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);

        Instant now = Instant.now();

        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executor.submit(() -> {
                try {
                    List<EventRequestDto> events = new ArrayList<>();
                    for (int j = 0; j < eventsPerThread; j++) {
                        String eventId = "E-" + threadId + "-" + j;
                        events.add(createValidEvent(eventId, "M-001", now.minus(j, ChronoUnit.SECONDS), 1000L, 0));
                    }
                    
                    BatchResponseDto response = eventService.processBatch(events);
                    if (response.getAccepted() + response.getDeduped() + response.getUpdated() == eventsPerThread) {
                        successCount.incrementAndGet();
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        executor.shutdown();

        // Verify all threads completed successfully
        assertEquals(threadCount, successCount.get());
        
        // Verify total event count is correct
        long totalEvents = eventRepository.count();
        assertEquals(threadCount * eventsPerThread, totalEvents);
    }

    @Test
    void testStatsCalculation_HealthyVsWarning() {
        Instant now = Instant.now();
        Instant start = now.minus(1, ChronoUnit.HOURS);
        Instant end = now;

        // Create events with defect rate < 2.0 (should be Healthy)
        // 1 defect per hour = 1.0 defects/hour
        EventRequestDto event1 = createValidEvent("E-1", "M-001", now.minus(30, ChronoUnit.MINUTES), 1000L, 1);

        eventService.processBatch(List.of(event1));
        StatsResponseDto stats1 = eventService.getStats("M-001", start, end);
        assertEquals("Healthy", stats1.getStatus());
        assertTrue(stats1.getAvgDefectRate() < 2.0);

        // Add more defects to exceed threshold (should be Warning)
        // 3 defects per hour = 3.0 defects/hour
        EventRequestDto event2 = createValidEvent("E-2", "M-001", now.minus(20, ChronoUnit.MINUTES), 1000L, 2);
        eventService.processBatch(List.of(event2));
        
        StatsResponseDto stats2 = eventService.getStats("M-001", start, end);
        assertEquals("Warning", stats2.getStatus());
        assertTrue(stats2.getAvgDefectRate() >= 2.0);
    }

    @Test
    void testTopDefectLines() {
        Instant now = Instant.now();
        Instant from = now.minus(2, ChronoUnit.HOURS);
        Instant to = now;

        // Create events for different lines
        EventRequestDto event1 = createValidEvent("E-1", "F01-L01-M-001", now.minus(30, ChronoUnit.MINUTES), 1000L, 10);
        EventRequestDto event2 = createValidEvent("E-2", "F01-L01-M-001", now.minus(20, ChronoUnit.MINUTES), 1000L, 5);
        EventRequestDto event3 = createValidEvent("E-3", "F01-L02-M-002", now.minus(10, ChronoUnit.MINUTES), 1000L, 3);
        EventRequestDto event4 = createValidEvent("E-4", "F01-L02-M-002", now.minus(5, ChronoUnit.MINUTES), 1000L, 2);

        eventService.processBatch(List.of(event1, event2, event3, event4));

        List<TopDefectLineDto> topLines = eventService.getTopDefectLines("F01", from, to, 10);

        assertEquals(2, topLines.size());
        assertEquals("L01", topLines.get(0).getLineId()); // Should be first (15 defects)
        assertEquals(15, topLines.get(0).getTotalDefects());
        assertEquals(2, topLines.get(0).getEventCount());
    }

    private EventRequestDto createValidEvent(String eventId, String machineId, Instant eventTime, Long durationMs, Integer defectCount) {
        EventRequestDto event = new EventRequestDto();
        event.setEventId(eventId);
        event.setMachineId(machineId);
        event.setEventTime(eventTime);
        event.setReceivedTime(Instant.now());
        event.setDurationMs(durationMs);
        event.setDefectCount(defectCount);
        return event;
    }
}

