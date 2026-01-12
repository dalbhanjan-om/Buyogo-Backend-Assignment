package com.Buyogo.Factory.Controller;

import com.Buyogo.Factory.Dtos.BatchResponseDto;
import com.Buyogo.Factory.Dtos.EventRequestDto;
import com.Buyogo.Factory.Service.EventService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/events")
@RequiredArgsConstructor
public class EventController {

    private final EventService eventService;

    @PostMapping("/batch")
    public ResponseEntity<BatchResponseDto> ingestBatch(@RequestBody List<EventRequestDto> events) {
        BatchResponseDto response = eventService.processBatch(events);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }
}

