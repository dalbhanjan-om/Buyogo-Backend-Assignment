package com.Buyogo.Factory.Controller;

import com.Buyogo.Factory.Dtos.StatsResponseDto;
import com.Buyogo.Factory.Dtos.TopDefectLineDto;
import com.Buyogo.Factory.Service.EventService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/stats")
@RequiredArgsConstructor
public class StatsController {

    private final EventService eventService;

    @GetMapping
    public ResponseEntity<StatsResponseDto> getStats(
            @RequestParam String machineId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant start,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant end) {
        
        StatsResponseDto stats = eventService.getStats(machineId, start, end);
        return ResponseEntity.ok(stats);
    }

    @GetMapping("/top-defect-lines")
    public ResponseEntity<List<TopDefectLineDto>> getTopDefectLines(
            @RequestParam String factoryId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "10") int limit) {
        
        List<TopDefectLineDto> topLines = eventService.getTopDefectLines(factoryId, from, to, limit);
        return ResponseEntity.ok(topLines);
    }
}

