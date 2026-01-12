package com.Buyogo.Factory.Dtos;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchResponseDto {
    private int accepted;
    private int deduped;
    private int updated;
    private int rejected;
    private List<RejectionDto> rejections;
}

