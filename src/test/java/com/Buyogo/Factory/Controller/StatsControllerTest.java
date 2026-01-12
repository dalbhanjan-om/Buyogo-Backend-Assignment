package com.Buyogo.Factory.Controller;

import com.Buyogo.Factory.Dtos.EventRequestDto;
import com.Buyogo.Factory.Service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.temporal.ChronoUnit;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:testdb",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class StatsControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventService eventService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        
        // Setup test data
        Instant now = Instant.now();
        List<EventRequestDto> events = List.of(
            createValidEvent("E-1", "M-001", now.minus(30, ChronoUnit.MINUTES), 1000L, 2),
            createValidEvent("E-2", "M-001", now.minus(20, ChronoUnit.MINUTES), 1000L, 3),
            createValidEvent("E-3", "M-001", now.minus(10, ChronoUnit.MINUTES), 1000L, -1) // Unknown defect
        );
        eventService.processBatch(events);
    }

    @Test
    void testGetStats_Success() throws Exception {
        Instant now = Instant.now();
        Instant start = now.minus(1, ChronoUnit.HOURS);
        Instant end = now;

        mockMvc.perform(get("/stats")
                .param("machineId", "M-001")
                .param("start", start.toString())
                .param("end", end.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.machineId").value("M-001"))
                .andExpect(jsonPath("$.eventsCount").value(3))
                .andExpect(jsonPath("$.defectsCount").value(5)) // -1 is ignored
                .andExpect(jsonPath("$.status").exists());
    }

    @Test
    void testGetTopDefectLines_Success() throws Exception {
        Instant now = Instant.now();
        
        // Create events for different lines
        List<EventRequestDto> events = List.of(
            createValidEvent("E-4", "F01-L01-M-001", now.minus(30, ChronoUnit.MINUTES), 1000L, 10),
            createValidEvent("E-5", "F01-L01-M-001", now.minus(20, ChronoUnit.MINUTES), 1000L, 5),
            createValidEvent("E-6", "F01-L02-M-002", now.minus(10, ChronoUnit.MINUTES), 1000L, 3)
        );
        eventService.processBatch(events);

        Instant from = now.minus(1, ChronoUnit.HOURS);
        Instant to = now;

        mockMvc.perform(get("/stats/top-defect-lines")
                .param("factoryId", "F01")
                .param("from", from.toString())
                .param("to", to.toString())
                .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].lineId").exists())
                .andExpect(jsonPath("$[0].totalDefects").exists())
                .andExpect(jsonPath("$[0].eventCount").exists())
                .andExpect(jsonPath("$[0].defectsPercent").exists());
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

