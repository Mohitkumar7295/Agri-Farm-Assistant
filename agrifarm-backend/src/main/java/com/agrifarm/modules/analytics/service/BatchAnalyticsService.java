package com.agrifarm.modules.analytics.service;

import com.agrifarm.modules.analytics.dto.BatchAnalyticsDto;
import com.agrifarm.modules.farm.service.FarmService;
import com.agrifarm.modules.feeding.model.DailyFeedLog;
import com.agrifarm.modules.feeding.repository.DailyFeedLogRepository;
import com.agrifarm.modules.finance.model.ExpenseRecord;
import com.agrifarm.modules.finance.repository.ExpenseRepository;
import com.agrifarm.modules.fisheries.model.FishBatch;
import com.agrifarm.modules.fisheries.model.PolycultureStock;
import com.agrifarm.modules.fisheries.model.Pond;
import com.agrifarm.modules.fisheries.repository.FishBatchRepository;
import com.agrifarm.modules.fisheries.repository.PolycultureStockRepository;
import com.agrifarm.modules.fisheries.repository.PondRepository;
import com.agrifarm.modules.growth.model.SamplingLog;
import com.agrifarm.modules.growth.repository.SamplingLogRepository;
import com.agrifarm.modules.mortality.model.MortalityRecord;
import com.agrifarm.modules.mortality.repository.MortalityRepository;
import com.agrifarm.modules.mortality.service.SafeMortalityService;
import com.agrifarm.modules.poultry.model.PoultryBatch;
import com.agrifarm.modules.poultry.model.PoultryShed;
import com.agrifarm.modules.poultry.repository.PoultryBatchRepository;
import com.agrifarm.modules.poultry.repository.PoultryShedRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Computes operational and financial KPIs + time-series analytics for Fisheries and Poultry batches.
 */
@Service
@RequiredArgsConstructor
public class BatchAnalyticsService {

    private final FarmService farmService;
    private final FishBatchRepository fishBatchRepository;
    private final PolycultureStockRepository polycultureStockRepository;
    private final PondRepository pondRepository;
    private final PoultryBatchRepository poultryBatchRepository;
    private final PoultryShedRepository poultryShedRepository;
    private final DailyFeedLogRepository feedLogRepository;
    private final SamplingLogRepository samplingLogRepository;
    private final MortalityRepository mortalityRepository;
    private final SafeMortalityService safeMortalityService;
    private final ExpenseRepository expenseRepository;

    @Transactional(readOnly = true)
    public BatchAnalyticsDto getBatchAnalytics(UUID batchId) {
        UUID userId = farmService.requireCurrentUserId();

        Optional<FishBatch> fishOpt = fishBatchRepository.findById(batchId);
        if (fishOpt.isPresent()) {
            return buildFisheriesAnalytics(fishOpt.get(), userId);
        }

        PoultryBatch poultryBatch = poultryBatchRepository.findById(batchId)
                .orElseThrow(() -> new IllegalArgumentException("Batch not found: " + batchId));
        return buildPoultryAnalytics(poultryBatch, userId);
    }

    private BatchAnalyticsDto buildFisheriesAnalytics(FishBatch batch, UUID userId) {
        Pond pond = pondRepository.findById(batch.getPondId())
                .orElseThrow(() -> new IllegalArgumentException("Pond not found for batch: " + batch.getId()));
        farmService.requireOwnedFarm(pond.getFarmId());

        List<PolycultureStock> stocks = batch.getStocks() != null ? batch.getStocks() : List.of();
        int initialCount = stocks.stream().mapToInt(s -> s.getInitialQuantity() != null ? s.getInitialQuantity() : 0).sum();
        int currentCount = stocks.stream().mapToInt(s -> s.getCurrentQuantity() != null ? s.getCurrentQuantity() : 0).sum();

        double initialBiomassKg = stocks.stream()
                .mapToDouble(s -> ((s.getInitialQuantity() != null ? s.getInitialQuantity() : 0)
                        * (s.getInitialAvgWeightGrams() != null ? s.getInitialAvgWeightGrams() : 0.0)) / 1000.0)
                .sum();

        double initialAvgWeightGrams = initialCount > 0 ? (initialBiomassKg * 1000.0) / initialCount : 0.0;

        List<SamplingLog> samplings = samplingLogRepository.findAllByBatchIdOrderBySamplingDateAsc(batch.getId());
        double latestAvgWeightGrams;
        if (!samplings.isEmpty()) {
            latestAvgWeightGrams = samplings.get(samplings.size() - 1).getAverageWeightGrams();
        } else {
            double stockBiomassG = stocks.stream()
                    .mapToDouble(s -> (s.getCurrentQuantity() != null ? s.getCurrentQuantity() : 0)
                            * (s.getCurrentAvgWeightGrams() != null ? s.getCurrentAvgWeightGrams() : 0.0))
                    .sum();
            latestAvgWeightGrams = currentCount > 0 ? stockBiomassG / currentCount : initialAvgWeightGrams;
        }

        List<DailyFeedLog> feedLogs = feedLogRepository.findAllByEntityIdOrderByLoggedAtAsc(batch.getId());
        if (feedLogs.isEmpty()) {
            feedLogs = feedLogRepository.findAllByEntityIdOrderByLoggedAtAsc(pond.getId());
        }

        List<MortalityRecord> mortalities = new ArrayList<>(mortalityRepository.findAllByEntityIdOrderByLogDateAsc(batch.getId()));
        for (PolycultureStock st : stocks) {
            mortalities.addAll(mortalityRepository.findAllByEntityIdOrderByLogDateAsc(st.getId()));
        }
        List<ExpenseRecord> expenses = expenseRepository.findAllByBatchIdAndUserIdOrderByIncurredOnAsc(batch.getId(), userId);

        return assembleAnalytics(
                batch.getId(),
                batch.getBatchCode(),
                "FISHERIES",
                batch.getStatus(),
                batch.getStockingDate(),
                initialCount,
                currentCount,
                initialAvgWeightGrams,
                latestAvgWeightGrams,
                initialBiomassKg,
                batch.getTargetHarvestWeightGrams(),
                batch.getExpectedMarketPricePerKg(),
                feedLogs,
                samplings,
                mortalities,
                expenses
        );
    }

    private BatchAnalyticsDto buildPoultryAnalytics(PoultryBatch batch, UUID userId) {
        PoultryShed shed = poultryShedRepository.findById(batch.getShedId())
                .orElseThrow(() -> new IllegalArgumentException("Shed not found for batch: " + batch.getId()));
        farmService.requireOwnedFarm(shed.getFarmId());

        int initialCount = batch.getInitialQuantity() != null ? batch.getInitialQuantity() : 0;
        int currentCount = batch.getCurrentQuantity() != null ? batch.getCurrentQuantity() : 0;
        double initialAvgWeightGrams = batch.getInitialAvgWeightGrams() != null ? batch.getInitialAvgWeightGrams() : 0.0;
        double initialBiomassKg = (initialCount * initialAvgWeightGrams) / 1000.0;

        List<SamplingLog> samplings = samplingLogRepository.findAllByBatchIdOrderBySamplingDateAsc(batch.getId());
        double latestAvgWeightGrams = !samplings.isEmpty()
                ? samplings.get(samplings.size() - 1).getAverageWeightGrams()
                : (batch.getCurrentAvgWeightGrams() != null ? batch.getCurrentAvgWeightGrams() : initialAvgWeightGrams);

        List<DailyFeedLog> feedLogs = feedLogRepository.findAllByEntityIdOrderByLoggedAtAsc(batch.getId());
        if (feedLogs.isEmpty()) {
            feedLogs = feedLogRepository.findAllByEntityIdOrderByLoggedAtAsc(shed.getId());
        }

        List<MortalityRecord> mortalities = new ArrayList<>(mortalityRepository.findAllByEntityIdOrderByLogDateAsc(batch.getId()));
        for (PolycultureStock st : stocks) {
            mortalities.addAll(mortalityRepository.findAllByEntityIdOrderByLogDateAsc(st.getId()));
        }
        List<ExpenseRecord> expenses = expenseRepository.findAllByBatchIdAndUserIdOrderByIncurredOnAsc(batch.getId(), userId);

        return assembleAnalytics(
                batch.getId(),
                batch.getBatchCode(),
                "POULTRY",
                batch.getStatus(),
                batch.getHatchDate(),
                initialCount,
                currentCount,
                initialAvgWeightGrams,
                latestAvgWeightGrams,
                initialBiomassKg,
                batch.getTargetHarvestWeightGrams(),
                batch.getExpectedMarketPricePerKg(),
                feedLogs,
                samplings,
                mortalities,
                expenses
        );
    }

    private BatchAnalyticsDto assembleAnalytics(
            UUID batchId,
            String batchCode,
            String domain,
            String status,
            LocalDate startDate,
            int initialCount,
            int currentCount,
            double initialAvgWeightGrams,
            double latestAvgWeightGrams,
            double initialBiomassKg,
            Double targetHarvestWeightGrams,
            BigDecimal expectedMarketPricePerKg,
            List<DailyFeedLog> feedLogs,
            List<SamplingLog> samplings,
            List<MortalityRecord> mortalities,
            List<ExpenseRecord> expenses
    ) {
        int loggedMortality = mortalities.stream().mapToInt(m -> m.getDeadCount() != null ? m.getDeadCount() : 0).sum();
        int totalMortalityCount = Math.max(loggedMortality, Math.max(0, initialCount - currentCount));

        double estimatedBiomassKg = round2((currentCount * latestAvgWeightGrams) / 1000.0);
        double roundedInitialBiomassKg = round2(initialBiomassKg);
        double totalWeightGainKg = round2(estimatedBiomassKg - roundedInitialBiomassKg);

        // 1. Feed Series (daily + cumulative)
        Map<LocalDate, double[]> dailyFeedMap = new TreeMap<>();
        double totalFeedGivenKg = 0.0;
        for (DailyFeedLog log : feedLogs) {
            LocalDate d = log.getLoggedAt().atZone(ZoneId.systemDefault()).toLocalDate();
            double qty = log.getQuantityKg() != null ? log.getQuantityKg() : 0.0;
            double cost = qty * (log.getCostPerKg() != null ? log.getCostPerKg() : 0.0);
            totalFeedGivenKg += qty;
            dailyFeedMap.compute(d, (k, v) -> v == null ? new double[]{qty, cost} : new double[]{v[0] + qty, v[1] + cost});
        }
        totalFeedGivenKg = round2(totalFeedGivenKg);

        List<BatchAnalyticsDto.FeedSeriesPoint> feedSeries = new ArrayList<>();
        double runningFeed = 0.0;
        for (Map.Entry<LocalDate, double[]> entry : dailyFeedMap.entrySet()) {
            double dailyKg = round2(entry.getValue()[0]);
            runningFeed = round2(runningFeed + dailyKg);
            feedSeries.add(BatchAnalyticsDto.FeedSeriesPoint.builder()
                    .date(entry.getKey())
                    .dailyFeedKg(dailyKg)
                    .cumulativeFeedKg(runningFeed)
                    .feedCostInr(BigDecimal.valueOf(entry.getValue()[1]).setScale(2, RoundingMode.HALF_UP))
                    .build());
        }

        // 2. FCR Summary (safe divide-by-zero)
        Double fcr = totalWeightGainKg > 0.0 ? round2(totalFeedGivenKg / totalWeightGainKg) : null;

        // 3. Survival & Mortality Rates (%)
        double survivalRate = initialCount > 0 ? round2(((double) currentCount / initialCount) * 100.0) : 0.0;
        double mortalityRate = initialCount > 0 ? round2(100.0 - survivalRate) : 0.0;

        // 4. Expense Series (byDate & byCategory)
        Map<LocalDate, BigDecimal> expenseByDateMap = new TreeMap<>();
        Map<String, BigDecimal> expenseByCategory = new LinkedHashMap<>();
        BigDecimal totalBatchExpense = BigDecimal.ZERO;
        for (ExpenseRecord exp : expenses) {
            BigDecimal amt = exp.getAmountInr() != null ? exp.getAmountInr() : BigDecimal.ZERO;
            totalBatchExpense = totalBatchExpense.add(amt);
            LocalDate date = exp.getIncurredOn() != null ? exp.getIncurredOn() : LocalDate.now();
            expenseByDateMap.merge(date, amt, BigDecimal::add);
            String cat = exp.getCategory() != null ? exp.getCategory().toUpperCase(Locale.ROOT) : "OTHER";
            expenseByCategory.merge(cat, amt, BigDecimal::add);
        }
        totalBatchExpense = totalBatchExpense.setScale(2, RoundingMode.HALF_UP);

        List<BatchAnalyticsDto.ExpenseDatePoint> expenseByDate = expenseByDateMap.entrySet().stream()
                .map(e -> BatchAnalyticsDto.ExpenseDatePoint.builder()
                        .date(e.getKey())
                        .amountInr(e.getValue().setScale(2, RoundingMode.HALF_UP))
                        .build())
                .toList();

        // 5. Financial KPIs
        BigDecimal costPerKgProduced = estimatedBiomassKg > 0.0
                ? totalBatchExpense.divide(BigDecimal.valueOf(estimatedBiomassKg), 2, RoundingMode.HALF_UP)
                : null;

        BigDecimal marketPrice = expectedMarketPricePerKg != null ? expectedMarketPricePerKg : BigDecimal.ZERO;
        BigDecimal projectedRevenue = BigDecimal.valueOf(estimatedBiomassKg)
                .multiply(marketPrice)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal netProfitLoss = projectedRevenue.subtract(totalBatchExpense).setScale(2, RoundingMode.HALF_UP);

        // 6. FCR Time Series across Sampling Dates
        List<BatchAnalyticsDto.FcrSeriesPoint> fcrSeries = new ArrayList<>();
        for (SamplingLog s : samplings) {
            LocalDate sDate = s.getSamplingDate();
            double cumFeedUpToDate = feedSeries.stream()
                    .filter(f -> !f.getDate().isAfter(sDate))
                    .reduce((first, second) -> second)
                    .map(BatchAnalyticsDto.FeedSeriesPoint::getCumulativeFeedKg)
                    .orElse(0.0);

            double sampleBiomass = s.getEstimatedBiomassKg() != null && s.getEstimatedBiomassKg() > 0
                    ? round2(s.getEstimatedBiomassKg())
                    : round2((currentCount * s.getAverageWeightGrams()) / 1000.0);

            double gainAtSample = round2(sampleBiomass - roundedInitialBiomassKg);
            Double sampleFcr = gainAtSample > 0.0 ? round2(cumFeedUpToDate / gainAtSample) : null;

            fcrSeries.add(BatchAnalyticsDto.FcrSeriesPoint.builder()
                    .date(sDate)
                    .avgWeightGrams(round2(s.getAverageWeightGrams()))
                    .estimatedBiomassKg(sampleBiomass)
                    .cumulativeFeedKg(cumFeedUpToDate)
                    .weightGainKg(gainAtSample)
                    .fcr(sampleFcr)
                    .build());
        }

        BatchAnalyticsDto.Summary summary = BatchAnalyticsDto.Summary.builder()
                .batchId(batchId)
                .batchCode(batchCode)
                .domain(domain)
                .status(status)
                .startDate(startDate)
                .initialStockCount(initialCount)
                .currentAliveCount(currentCount)
                .totalMortalityCount(totalMortalityCount)
                .initialAvgWeightGrams(round2(initialAvgWeightGrams))
                .latestAvgWeightGrams(round2(latestAvgWeightGrams))
                .initialBiomassKg(roundedInitialBiomassKg)
                .estimatedBiomassKg(estimatedBiomassKg)
                .totalWeightGainKg(totalWeightGainKg)
                .totalFeedGivenKg(totalFeedGivenKg)
                .fcr(fcr)
                .survivalRatePercent(survivalRate)
                .mortalityRatePercent(mortalityRate)
                .totalBatchExpenseInr(totalBatchExpense)
                .costPerKgProducedInr(costPerKgProduced)
                .targetHarvestWeightGrams(targetHarvestWeightGrams)
                .expectedMarketPricePerKg(expectedMarketPricePerKg)
                .projectedRevenueInr(projectedRevenue)
                .netProfitLossInr(netProfitLoss)
                .build();

        return BatchAnalyticsDto.builder()
                .summary(summary)
                .feedSeries(feedSeries)
                .expenseSeries(BatchAnalyticsDto.ExpenseSeries.builder()
                        .byDate(expenseByDate)
                        .byCategory(expenseByCategory)
                        .build())
                .fcrSeries(fcrSeries)
                .build();
    }

    @Transactional
    public BatchAnalyticsDto logFeed(UUID batchId, LocalDate date, String feedType, double weightKg, Double costPerKg) {
        UUID userId = farmService.requireCurrentUserId();
        String entityType = resolveOwnedBatchDomain(batchId);
        LocalDate effectiveDate = date != null ? date : LocalDate.now();
        DailyFeedLog log = DailyFeedLog.builder()
                .userId(userId)
                .entityType(entityType)
                .entityId(batchId)
                .feedType(feedType != null && !feedType.isBlank() ? feedType.trim() : "Standard Feed")
                .quantityKg(weightKg)
                .costPerKg(costPerKg)
                .loggedAt(effectiveDate.atStartOfDay(ZoneId.systemDefault()).toInstant())
                .build();
        feedLogRepository.save(log);
        return getBatchAnalytics(batchId);
    }

    @Transactional
    public BatchAnalyticsDto logMortality(UUID batchId, LocalDate date, int count, String reason) {
        String entityType = resolveOwnedBatchDomain(batchId);
        LocalDate effectiveDate = date != null ? date : LocalDate.now();
        if ("POULTRY".equals(entityType)) {
            safeMortalityService.recordMortality("POULTRY_BATCH", batchId, count, reason, null, effectiveDate);
        } else {
            FishBatch batch = fishBatchRepository.findById(batchId)
                    .orElseThrow(() -> new IllegalArgumentException("Batch not found: " + batchId));
            PolycultureStock targetStock = (batch.getStocks() != null ? batch.getStocks() : List.<PolycultureStock>of()).stream()
                    .filter(s -> s.getCurrentQuantity() != null && s.getCurrentQuantity() >= count)
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Insufficient fish stock for mortality count: " + count));
            safeMortalityService.recordMortality("POLYCULTURE_STOCK", targetStock.getId(), count, reason, null, effectiveDate);
        }
        return getBatchAnalytics(batchId);
    }

    @Transactional
    public BatchAnalyticsDto logSampling(UUID batchId, LocalDate date, double avgBodyWeightGrams) {
        UUID userId = farmService.requireCurrentUserId();
        String entityType = resolveOwnedBatchDomain(batchId);
        LocalDate effectiveDate = date != null ? date : LocalDate.now();
        int currentCount = 0;
        if ("POULTRY".equals(entityType)) {
            PoultryBatch pb = poultryBatchRepository.findById(batchId)
                    .orElseThrow(() -> new IllegalArgumentException("Poultry batch not found: " + batchId));
            pb.setCurrentAvgWeightGrams(avgBodyWeightGrams);
            poultryBatchRepository.save(pb);
            currentCount = pb.getCurrentQuantity() != null ? pb.getCurrentQuantity() : 0;
        } else {
            FishBatch fb = fishBatchRepository.findById(batchId)
                    .orElseThrow(() -> new IllegalArgumentException("Fish batch not found: " + batchId));
            List<PolycultureStock> stocks = fb.getStocks() != null ? fb.getStocks() : List.of();
            for (PolycultureStock st : stocks) {
                st.setCurrentAvgWeightGrams(avgBodyWeightGrams);
                currentCount += st.getCurrentQuantity() != null ? st.getCurrentQuantity() : 0;
            }
            polycultureStockRepository.saveAll(stocks);
        }

        double estBiomassKg = round2((currentCount * avgBodyWeightGrams) / 1000.0);
        samplingLogRepository.save(SamplingLog.builder()
                .userId(userId)
                .entityType(entityType)
                .batchId(batchId)
                .sampleSizeCount(Math.max(1, Math.min(30, currentCount)))
                .averageWeightGrams(avgBodyWeightGrams)
                .samplingDate(effectiveDate)
                .estimatedBiomassKg(estBiomassKg)
                .build());

        return getBatchAnalytics(batchId);
    }

    private String resolveOwnedBatchDomain(UUID batchId) {
        Optional<FishBatch> fishOpt = fishBatchRepository.findById(batchId);
        if (fishOpt.isPresent()) {
            Pond pond = pondRepository.findById(fishOpt.get().getPondId())
                    .orElseThrow(() -> new IllegalArgumentException("Pond not found for batch: " + batchId));
            farmService.requireOwnedFarm(pond.getFarmId());
            return "FISHERIES";
        }
        PoultryBatch pb = poultryBatchRepository.findById(batchId)
                .orElseThrow(() -> new IllegalArgumentException("Batch not found: " + batchId));
        PoultryShed shed = poultryShedRepository.findById(pb.getShedId())
                .orElseThrow(() -> new IllegalArgumentException("Shed not found for batch: " + batchId));
        farmService.requireOwnedFarm(shed.getFarmId());
        return "POULTRY";
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
