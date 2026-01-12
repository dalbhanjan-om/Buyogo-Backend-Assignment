package com.Buyogo.Factory.Dtos;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class EventRequestDto {
    @JsonProperty("eventId")
    private String eventId;

    @JsonProperty("eventTime")
    private Instant eventTime;

    @JsonProperty("receivedTime")
    private Instant receivedTime; // Ignored, set by service

    @JsonProperty("machineId")
    private String machineId;

    @JsonProperty("durationMs")
    private Long durationMs;

    @JsonProperty("defectCount")
    private Integer defectCount;
}

