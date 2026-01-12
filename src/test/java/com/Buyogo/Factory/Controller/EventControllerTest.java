package com.Buyogo.Factory.Controller;

import com.Buyogo.Factory.Dtos.EventRequestDto;
import com.Buyogo.Factory.Repository.EventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:testdb",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
class EventControllerTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private EventRepository eventRepository;

    private MockMvc mockMvc;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        objectMapper = new ObjectMapper();
        eventRepository.deleteAll();
    }

    @Test
    void testBatchIngestion_Success() throws Exception {
        Instant now = Instant.now();
        List<EventRequestDto> events = List.of(
            createValidEvent("E-1", "M-001", now, 1000L, 0),
            createValidEvent("E-2", "M-001", now, 1500L, 1)
        );

        mockMvc.perform(post("/events/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(events)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(2))
                .andExpect(jsonPath("$.rejected").value(0));
    }

    @Test
    void testBatchIngestion_WithRejections() throws Exception {
        Instant now = Instant.now();
        List<EventRequestDto> events = List.of(
            createValidEvent("E-1", "M-001", now, 1000L, 0),
            createValidEvent("E-2", "M-001", now, -100L, 1), // Invalid duration
            createValidEvent("E-3", "M-001", now.plus(20, java.time.temporal.ChronoUnit.MINUTES), 1000L, 0) // Future time
        );

        mockMvc.perform(post("/events/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(events)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.rejected").value(2))
                .andExpect(jsonPath("$.rejections").isArray())
                .andExpect(jsonPath("$.rejections.length()").value(2));
    }

    @Test
    void testBatchIngestion_LargeBatch() throws Exception {
        Instant now = Instant.now();
        List<EventRequestDto> events = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            events.add(createValidEvent("E-" + i, "M-001", now.minus(i, java.time.temporal.ChronoUnit.SECONDS), 1000L, 0));
        }

        long startTime = System.currentTimeMillis();
        mockMvc.perform(post("/events/batch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(events)))
                .andExpect(status().isOk());
        long endTime = System.currentTimeMillis();

        // Should complete in under 1 second
        org.junit.jupiter.api.Assertions.assertTrue((endTime - startTime) < 1000, 
            "Batch processing took " + (endTime - startTime) + "ms, expected < 1000ms");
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

