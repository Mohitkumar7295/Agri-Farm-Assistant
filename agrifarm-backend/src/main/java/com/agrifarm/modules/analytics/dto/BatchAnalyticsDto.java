package com.agrifarm.modules.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BatchAnalyticsDto {

    private Summary summary;

    @Builder.Default
    private List<FeedSeriesPoint> feedSeries = new ArrayList<>();

    private ExpenseSeries expenseSeries;

    @Builder.Default
    private List<FcrSeriesPoint> fcrSeries = new ArrayList<>();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Summary {
        private UUID batchId;
        private String batchCode;
        private String domain; // FISHERIES or POULTRY
        private String status;
        private LocalDate startDate;

        private int initialStockCount;
        private int currentAliveCount;
        private int totalMortalityCount;

        private double initialAvgWeightGrams;
        private double latestAvgWeightGrams;
        private double initialBiomassKg;
        private double estimatedBiomassKg;
        private double totalWeightGainKg;

        private double totalFeedGivenKg;
        private Double fcr; // null when totalWeightGainKg <= 0

        private double survivalRatePercent;
        private double mortalityRatePercent;

        private BigDecimal totalBatchExpenseInr;
        private BigDecimal costPerKgProducedInr; // null when estimatedBiomassKg <= 0

        private Double targetHarvestWeightGrams;
        private BigDecimal expectedMarketPricePerKg;
        private BigDecimal projectedRevenueInr;
        private BigDecimal netProfitLossInr;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FeedSeriesPoint {
        private LocalDate date;
        private double dailyFeedKg;
        private double cumulativeFeedKg;
        private BigDecimal feedCostInr;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExpenseSeries {
        @Builder.Default
        private List<ExpenseDatePoint> byDate = new ArrayList<>();

        @Builder.Default
        private Map<String, BigDecimal> byCategory = new LinkedHashMap<>();
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExpenseDatePoint {
        private LocalDate date;
        private BigDecimal amountInr;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class FcrSeriesPoint {
        private LocalDate date;
        private double avgWeightGrams;
        private double estimatedBiomassKg;
        private double cumulativeFeedKg;
        private double weightGainKg;
        private Double fcr;
    }
}
