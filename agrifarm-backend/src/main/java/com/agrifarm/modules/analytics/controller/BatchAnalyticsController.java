package com.agrifarm.modules.analytics.controller;

import com.agrifarm.common.response.ApiResponse;
import com.agrifarm.modules.analytics.dto.BatchAnalyticsDto;
import com.agrifarm.modules.analytics.service.BatchAnalyticsService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Operational & Financial KPI + Time-Series Analytics & Quick-Log endpoint for Fisheries & Poultry batches.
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

    @PostMapping({"/api/batches/{id}/feed", "/api/v1/batches/{id}/feed"})
    public ResponseEntity<ApiResponse<BatchAnalyticsDto>> logFeed(
            @PathVariable("id") UUID batchId,
            @RequestBody FeedLogRequest req
    ) {
        BatchAnalyticsDto updated = batchAnalyticsService.logFeed(
                batchId, req.getDate(), req.getFeedType(), req.getWeightKg(), req.getCostPerKg());
        return ResponseEntity.ok(ApiResponse.success("Feed logged successfully", updated));
    }

    @PostMapping({"/api/batches/{id}/mortality", "/api/v1/batches/{id}/mortality"})
    public ResponseEntity<ApiResponse<BatchAnalyticsDto>> logMortality(
            @PathVariable("id") UUID batchId,
            @RequestBody MortalityLogRequest req
    ) {
        BatchAnalyticsDto updated = batchAnalyticsService.logMortality(
                batchId, req.getDate(), req.getCount(), req.getReason());
        return ResponseEntity.ok(ApiResponse.success("Mortality logged successfully", updated));
    }

    @PostMapping({"/api/batches/{id}/sampling", "/api/v1/batches/{id}/sampling"})
    public ResponseEntity<ApiResponse<BatchAnalyticsDto>> logSampling(
            @PathVariable("id") UUID batchId,
            @RequestBody SamplingLogRequest req
    ) {
        BatchAnalyticsDto updated = batchAnalyticsService.logSampling(
                batchId, req.getDate(), req.getAvgBodyWeightGrams());
        return ResponseEntity.ok(ApiResponse.success("Weight sample logged successfully", updated));
    }

    @Data
    public static class FeedLogRequest {
        private LocalDate date;
        private String feedType;
        private double weightKg;
        private Double costPerKg;
    }

    @Data
    public static class MortalityLogRequest {
        private LocalDate date;
        private int count;
        private String reason;
    }

    @Data
    public static class SamplingLogRequest {
        private LocalDate date;
        private double avgBodyWeightGrams;
    }
}
