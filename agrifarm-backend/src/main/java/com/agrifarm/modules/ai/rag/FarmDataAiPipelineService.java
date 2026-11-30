package com.agrifarm.modules.ai.rag;

import com.agrifarm.config.TenantContextHolder;
import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.farm.model.Farm;
import com.agrifarm.modules.farm.repository.FarmRepository;
import com.agrifarm.modules.feeding.model.DailyFeedLog;
import com.agrifarm.modules.feeding.repository.DailyFeedLogRepository;
import com.agrifarm.modules.finance.model.ExpenseRecord;
import com.agrifarm.modules.finance.repository.ExpenseRepository;
import com.agrifarm.modules.fisheries.model.FishBatch;
import com.agrifarm.modules.fisheries.model.PolycultureStock;
import com.agrifarm.modules.fisheries.model.Pond;
import com.agrifarm.modules.fisheries.repository.FishBatchRepository;
import com.agrifarm.modules.fisheries.repository.PondRepository;
import com.agrifarm.modules.mortality.model.MortalityRecord;
import com.agrifarm.modules.mortality.repository.MortalityRepository;
import com.agrifarm.modules.poultry.model.PoultryBatch;
import com.agrifarm.modules.poultry.model.PoultryShed;
import com.agrifarm.modules.poultry.model.VaccineSchedule;
import com.agrifarm.modules.poultry.repository.PoultryBatchRepository;
import com.agrifarm.modules.poultry.repository.PoultryShedRepository;
import com.agrifarm.modules.poultry.repository.VaccineScheduleRepository;
import com.agrifarm.modules.tasks.model.DailyTask;
import com.agrifarm.modules.tasks.repository.DailyTaskRepository;
import com.agrifarm.modules.waterquality.model.WaterTelemetryLog;
import com.agrifarm.modules.waterquality.repository.WaterTelemetryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Live Farm-Data-to-AI Pipeline:
 * Queries Supabase PostgreSQL across Farms, Fisheries, Poultry, Water Telemetry,
 * Feeding, Mortality, Vaccines, Financials, and Tasks, and hydrates ChatQueryDto
 * so every AI agent and Stage-2 verifier operates on real persisted farm state.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FarmDataAiPipelineService {

    private final FarmRepository farmRepository;
    private final PondRepository pondRepository;
    private final FishBatchRepository fishBatchRepository;
    private final WaterTelemetryRepository waterTelemetryRepository;
    private final PoultryShedRepository poultryShedRepository;
    private final PoultryBatchRepository poultryBatchRepository;
    private final VaccineScheduleRepository vaccineScheduleRepository;
    private final DailyFeedLogRepository feedLogRepository;
    private final MortalityRepository mortalityRepository;
    private final ExpenseRepository expenseRepository;
    private final DailyTaskRepository dailyTaskRepository;

    @Transactional(readOnly = true)
    public void enrichQueryWithLiveFarmData(ChatQueryDto query) {
        if (query == null) {
            return;
        }
        UUID userId = TenantContextHolder.getTenantId();
        if (userId == null) {
            return;
        }

        try {
            String liveSummary = buildLiveFarmContextSummary(userId, query);
            if (StringUtils.hasText(liveSummary)) {
                String existing = StringUtils.hasText(query.getFarmContextSummary())
                        ? query.getFarmContextSummary().trim() + "\n\n"
                        : "";
                query.setFarmContextSummary(existing + liveSummary);
            }
        } catch (Exception ex) {
            log.warn("FarmDataAiPipelineService skipped DB enrichment: {}", ex.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public String buildLiveFarmContextSummary(UUID userId, ChatQueryDto query) {
        if (userId == null) {
            return "";
        }

        List<Farm> farms = farmRepository.findAllByUserIdAndDeletedAtIsNull(userId);
        if (farms.isEmpty()) {
            return "";
        }

        Farm targetFarm = null;
        if (query != null && query.getFarmId() != null) {
            targetFarm = farms.stream()
                    .filter(f -> f.getId().equals(query.getFarmId()))
                    .findFirst()
                    .orElse(null);
        }
        if (targetFarm == null) {
            targetFarm = farms.get(0);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Live Supabase Farm Record:\n");
        sb.append("- Farm: ").append(targetFarm.getName())
                .append(" (Domain: ").append(targetFarm.getDomain());
        if (targetFarm.getTotalAreaAcres() != null) {
            sb.append(", Area: ").append(targetFarm.getTotalAreaAcres()).append(" acres");
        }
        sb.append(")\n");

        // Fisheries ponds & water telemetry
        List<Pond> ponds = pondRepository.findAllByFarmId(targetFarm.getId());
        if (!ponds.isEmpty()) {
            Pond targetPond = (query != null && query.getPondId() != null)
                    ? ponds.stream().filter(p -> p.getId().equals(query.getPondId())).findFirst().orElse(ponds.get(0))
                    : ponds.get(0);

            sb.append("- Pond: ").append(targetPond.getName())
                    .append(" (").append(targetPond.getWaterAreaAcres()).append(" ac, depth ")
                    .append(targetPond.getDepthFeet()).append(" ft, aerator: ")
                    .append(Boolean.TRUE.equals(targetPond.getHasAerator()) ? "Yes" : "No").append(")\n");

            List<FishBatch> fishBatches = fishBatchRepository.findAllByPondId(targetPond.getId());
            if (!fishBatches.isEmpty()) {
                FishBatch latestBatch = fishBatches.get(0);
                int totalFish = latestBatch.getStocks().stream()
                        .mapToInt(s -> s.getCurrentQuantity() != null ? s.getCurrentQuantity() : 0)
                        .sum();
                String speciesList = latestBatch.getStocks().stream()
                        .map(PolycultureStock::getSpecie)
                        .distinct()
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("IMC");
                sb.append("- Fish Batch: ").append(latestBatch.getBatchCode())
                        .append(" (Species: ").append(speciesList)
                        .append(", Stock: ").append(totalFish).append(" fish)\n");
                if (query != null && !StringUtils.hasText(query.getSpecies())) {
                    query.setSpecies(speciesList);
                }
            }

            List<WaterTelemetryLog> telemetryLogs = waterTelemetryRepository.findAllByPondIdOrderByLoggedAtDesc(targetPond.getId());
            if (!telemetryLogs.isEmpty()) {
                WaterTelemetryLog latestWater = telemetryLogs.get(0);
                sb.append("- Latest DB Water Telemetry: DO=").append(latestWater.getDissolvedOxygen())
                        .append(" mg/L, pH=").append(latestWater.getPh())
                        .append(", Temp=").append(latestWater.getTemperatureCelsius()).append(" C")
                        .append(", Alert=").append(latestWater.getAlertLevel()).append("\n");
                if (query != null) {
                    if (query.getDissolvedOxygen() == null) query.setDissolvedOxygen(latestWater.getDissolvedOxygen());
                    if (query.getPh() == null) query.setPh(latestWater.getPh());
                    if (query.getWaterTempC() == null) query.setWaterTempC(latestWater.getTemperatureCelsius());
                    if (query.getAmmoniaMgL() == null) query.setAmmoniaMgL(latestWater.getAmmoniaTan());
                    if (query.getNitriteMgL() == null) query.setNitriteMgL(latestWater.getNitrite());
                }
            }

            List<DailyFeedLog> pondFeeds = feedLogRepository.findAllByEntityIdOrderByLoggedAtDesc(targetPond.getId());
            if (!pondFeeds.isEmpty()) {
                sb.append("- Latest Pond Feed Log: ").append(pondFeeds.get(0).getQuantityKg())
                        .append(" kg (").append(pondFeeds.get(0).getFeedType()).append(")\n");
            }
        }

        // Poultry sheds, batches & vaccines
        List<PoultryShed> sheds = poultryShedRepository.findAllByFarmId(targetFarm.getId());
        if (!sheds.isEmpty()) {
            PoultryShed targetShed = (query != null && query.getShedId() != null)
                    ? sheds.stream().filter(s -> s.getId().equals(query.getShedId())).findFirst().orElse(sheds.get(0))
                    : sheds.get(0);

            sb.append("- Poultry Shed: ").append(targetShed.getShedName())
                    .append(" (Capacity: ").append(targetShed.getCapacityBirds()).append(" birds)\n");

            List<PoultryBatch> poultryBatches = poultryBatchRepository.findAllByShedId(targetShed.getId());
            if (!poultryBatches.isEmpty()) {
                PoultryBatch latestFlock = poultryBatches.get(0);
                long ageDays = ChronoUnit.DAYS.between(latestFlock.getHatchDate(), LocalDate.now());
                sb.append("- Poultry Batch: ").append(latestFlock.getBatchCode())
                        .append(" (Breed: ").append(latestFlock.getBreed())
                        .append(", Birds: ").append(latestFlock.getCurrentQuantity())
                        .append(", Age: ").append(Math.max(0, ageDays)).append(" days)\n");

                List<VaccineSchedule> pendingVaccines = vaccineScheduleRepository
                        .findAllByPoultryBatchIdOrderByScheduledDateAsc(latestFlock.getId())
                        .stream()
                        .filter(v -> !Boolean.TRUE.equals(v.getAdministered()))
                        .limit(2)
                        .toList();
                if (!pendingVaccines.isEmpty()) {
                    sb.append("- Upcoming Vaccines: ")
                            .append(pendingVaccines.stream()
                                    .map(v -> v.getVaccineName() + " (" + v.getScheduledDate() + ")")
                                    .reduce((a, b) -> a + ", " + b).orElse(""))
                            .append("\n");
                }

                List<MortalityRecord> mortalities = mortalityRepository.findAllByEntityIdOrderByLogDateDesc(latestFlock.getId());
                if (!mortalities.isEmpty()) {
                    int totalDead = mortalities.stream().mapToInt(MortalityRecord::getDeadCount).sum();
                    sb.append("- Total Recorded Flock Mortality: ").append(totalDead).append(" birds\n");
                }
            }
        }

        // Financials & Today's Pending Tasks
        List<ExpenseRecord> expenses = expenseRepository.findAllByFarmIdAndUserIdOrderByIncurredOnDesc(targetFarm.getId(), userId);
        if (!expenses.isEmpty()) {
            BigDecimal totalInr = expenses.stream()
                    .map(ExpenseRecord::getAmountInr)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            sb.append("- Total Farm Expenses Recorded: INR ").append(totalInr).append("\n");
        }

        List<DailyTask> todayTasks = dailyTaskRepository.findAllByUserIdAndDueDateOrderByCreatedAtDesc(userId, LocalDate.now())
                .stream()
                .filter(t -> !Boolean.TRUE.equals(t.getCompleted()))
                .limit(3)
                .toList();
        if (!todayTasks.isEmpty()) {
            sb.append("- Today's Pending Tasks: ")
                    .append(todayTasks.stream().map(DailyTask::getTitle).reduce((a, b) -> a + "; " + b).orElse(""))
                    .append("\n");
        }

        return sb.toString().trim();
    }
}
