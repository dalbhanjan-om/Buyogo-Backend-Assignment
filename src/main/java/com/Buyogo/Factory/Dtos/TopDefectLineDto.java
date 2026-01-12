package com.Buyogo.Factory.Dtos;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TopDefectLineDto {
    private String lineId;
    private long totalDefects;
    private long eventCount;
    private double defectsPercent;
}

