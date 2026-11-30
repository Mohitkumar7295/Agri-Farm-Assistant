package com.agrifarm.modules.analytics.controller;

import com.agrifarm.common.response.ApiResponse;
import com.agrifarm.modules.analytics.dto.BatchAnalyticsDto;
import com.agrifarm.modules.analytics.service.BatchAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Operational & Financial KPI + Time-Series Analytics endpoint for Fisheries & Poultry batches.
 */
@RestController
@RequiredArgsConstructor
public class BatchAnalyticsController {

    private final BatchAnalyticsService batchAnalyticsService;

    @GetMapping({"/api/batches/{id}/analytics", "/api/v1/batches/{id}/analytics"})
    public ResponseEntity<ApiResponse<BatchAnalyticsDto>> getBatchAnalytics(@PathVariable("id") UUID batchId) {
        BatchAnalyticsDto analytics = batchAnalyticsService.getBatchAnalytics(batchId);
        return ResponseEntity.ok(ApiResponse.success("Batch analytics retrieved successfully", analytics));
    }
}
