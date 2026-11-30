package com.agrifarm.modules.tasks.service;

import com.agrifarm.modules.ai.rag.FarmDataAiPipelineService;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.tasks.model.DailyTask;
import com.agrifarm.modules.tasks.repository.DailyTaskRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Generates batch-specific, ICAR-grounded daily operational tasks using Spring AI + Gemini,
 * with telemetry-aware deterministic fallback and Supabase persistence.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiDailyTaskGeneratorService {

    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;
    private final PgVectorKnowledgeRetriever knowledgeRetriever;
    private final DailyTaskRepository dailyTaskRepository;
    private final FarmDataAiPipelineService farmDataAiPipelineService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Data
    @Builder
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class TaskGenerateRequest {
        private UUID farmId;
        private String domain; // fisheries or poultry
        private String batchId;
        private String batchName;
        private String speciesOrBreed;
        private Integer ageDays;
        private Integer currentCount;
        private Double avgWeightGrams;
        private Double latestFeedKg;
        private Double fcr;
        private Double dissolvedOxygen;
        private Double ph;
        private Double waterTempC;
        private Double ammoniaMgL;
        private Double ambientTempC;
        private Double relativeHumidity;
        private String vaccinationStatus;
        private String language;
        @Builder.Default
        private Boolean saveToDb = true;
    }

    @Data
    @Builder
    @lombok.NoArgsConstructor
    @lombok.AllArgsConstructor
    public static class GeneratedTaskDto {
        private String id;
        private String batchId;
        private String domain;
        private String titleEn;
        private String titleHi;
        private String descriptionEn;
        private String descriptionHi;
        private String time;
        private String priority; // critical, high, routine
        private String status;   // pending
        private String category;
        private boolean aiGenerated;
    }

    @Transactional
    public List<GeneratedTaskDto> generateDailyTasks(TaskGenerateRequest req, UUID userId) {
        String domain = StringUtils.hasText(req.getDomain())
                ? req.getDomain().trim().toLowerCase(Locale.ROOT)
                : "fisheries";

        String liveDbContext = userId != null
                ? farmDataAiPipelineService.buildLiveFarmContextSummary(userId, null)
                : "";

        List<GeneratedTaskDto> tasks = tryGenerateWithGemini(req, domain, liveDbContext);
        if (tasks.isEmpty()) {
            tasks = buildTelemetryAwareIcarTasks(req, domain);
        }

        if (userId != null && Boolean.TRUE.equals(req.getSaveToDb())) {
            String lang = StringUtils.hasText(req.getLanguage()) ? req.getLanguage() : "en";
            List<DailyTask> entities = tasks.stream()
                    .map(t -> DailyTask.builder()
                            .userId(userId)
                            .farmId(req.getFarmId())
                            .title("hi".equalsIgnoreCase(lang) ? t.getTitleHi() : t.getTitleEn())
                            .description("hi".equalsIgnoreCase(lang) ? t.getDescriptionHi() : t.getDescriptionEn())
                            .domain(domain.toUpperCase(Locale.ROOT))
                            .priority(mapDbPriority(t.getPriority()))
                            .dueDate(LocalDate.now())
                            .completed(false)
                            .build())
                    .toList();
            dailyTaskRepository.saveAll(entities);
        }

        return tasks;
    }

    private List<GeneratedTaskDto> tryGenerateWithGemini(TaskGenerateRequest req, String domain, String liveDbContext) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        if (builder == null) {
            return List.of();
        }
        try {
            String domainKey = "poultry".equals(domain) ? "POULTRY" : "FISHERIES";
            List<PgVectorKnowledgeRetriever.CitedKnowledge> citations = knowledgeRetriever.retrieveWithCitations(
                    "daily management feeding water quality vaccination tasks " + (req.getSpeciesOrBreed() != null ? req.getSpeciesOrBreed() : ""),
                    domainKey,
                    req.getSpeciesOrBreed(),
                    4
            );
            String protocols = citations.stream()
                    .map(c -> c.getCitationLabel() + ": " + c.getContent())
                    .collect(Collectors.joining("\n"));

            String sys = """
                    You are AgriFarmAssistant AI Task Planner. Generate 5 to 6 practical daily farm tasks for today based on ICAR-CIFA / ICAR-CARI protocols and the live batch telemetry.
                    Respond ONLY with a valid JSON array (no markdown fences) where each object has exact string fields:
                    titleEn, titleHi, descriptionEn, descriptionHi, time (e.g. "06:00 AM"), priority ("critical" | "high" | "routine"), category.
                    """;
            String usr = String.format(
                    "Domain: %s\nBatch: %s\nSpecies/Breed: %s\nCount: %s\nAgeDays: %s\nFeedKg: %s\nFCR: %s\nDO: %s\npH: %s\nWaterTempC: %s\nAmmonia: %s\nShedTempC: %s\nRH: %s\nVaccination: %s\nLive Supabase Farm State:\n%s\nICAR Context:\n%s",
                    domain, req.getBatchName(), req.getSpeciesOrBreed(), req.getCurrentCount(), req.getAgeDays(),
                    req.getLatestFeedKg(), req.getFcr(), req.getDissolvedOxygen(), req.getPh(), req.getWaterTempC(),
                    req.getAmmoniaMgL(), req.getAmbientTempC(), req.getRelativeHumidity(), req.getVaccinationStatus(),
                    liveDbContext, protocols
            );

            String raw = builder.build()
                    .prompt(new Prompt(List.of(new SystemMessage(sys), new UserMessage(usr))))
                    .call()
                    .content();

            if (!StringUtils.hasText(raw)) {
                return List.of();
            }
            String cleaned = raw.trim();
            if (cleaned.startsWith("```")) {
                cleaned = cleaned.replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "").trim();
            }
            List<GeneratedTaskDto> parsed = objectMapper.readValue(cleaned, new TypeReference<>() {});
            for (int i = 0; i < parsed.size(); i++) {
                GeneratedTaskDto t = parsed.get(i);
                t.setId("ai-task-" + System.currentTimeMillis() + "-" + i);
                t.setBatchId(req.getBatchId());
                t.setDomain(domain);
                t.setStatus("pending");
                t.setAiGenerated(true);
            }
            return parsed;
        } catch (Exception ex) {
            log.warn("Gemini AI task generation failed, using telemetry-aware ICAR planner: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<GeneratedTaskDto> buildTelemetryAwareIcarTasks(TaskGenerateRequest req, String domain) {
        List<GeneratedTaskDto> list = new ArrayList<>();
        String batchId = req.getBatchId() != null ? req.getBatchId() : "batch-default";
        String batchName = req.getBatchName() != null ? req.getBatchName() : "Active Batch";
        long ts = System.currentTimeMillis();

        if ("poultry".equals(domain)) {
            double temp = req.getAmbientTempC() != null ? req.getAmbientTempC() : 27.0;
            double rh = req.getRelativeHumidity() != null ? req.getRelativeHumidity() : 62.0;
            double thi = 0.8 * temp + (rh / 100.0) * (temp - 14.4) + 46.4;
            int age = req.getAgeDays() != null ? req.getAgeDays() : 14;
            double feedKg = req.getLatestFeedKg() != null ? req.getLatestFeedKg() : 80.0;

            if (thi >= 76.0) {
                list.add(task(ts + 1, batchId, domain,
                        "Activate Roof Sprinklers, Foggers & Electrolytes (High THI " + Math.round(thi) + ")",
                        "उच्च तापमान तनाव (THI " + Math.round(thi) + "): रूफ स्प्रिंकलर, फॉगर एवं इलेक्ट्रोलाइट चलाएं",
                        "Shed THI is " + String.format("%.1f", thi) + " (>= 76 Danger). Turn on foggers/fans and add Vitamin C + KCl electrolytes to drinking water.",
                        "शेड THI " + String.format("%.1f", thi) + " है। फॉगर व पंखे चालू करें तथा पीने के पानी में विटामिन-सी व इलेक्ट्रोलाइट मिलाएं।",
                        "11:00 AM", "critical", "Thermal Control"));
            }

            if ((age >= 5 && age <= 7) || (age >= 12 && age <= 14) || (age >= 21 && age <= 24) || (age >= 28 && age <= 30)) {
                list.add(task(ts + 2, batchId, domain,
                        "ICAR-CARI Scheduled Vaccination Check (Day " + age + ")",
                        "ICAR-CARI निर्धारित टीकाकरण जांच (दिवस " + age + ")",
                        "Batch " + batchName + " is at Day " + age + ". Verify Ranikhet (Day 5-7 / 21-24) or IBD (Day 12-14 / 28-30) immunization with cold-chain compliance.",
                        "बैच " + batchName + " दिवस " + age + " पर है। रानीखेत या IBD टीकाकरण एवं कोल्ड-चेन की पुष्टि करें।",
                        "06:30 AM", "critical", "Vaccination"));
            }

            list.add(task(ts + 3, batchId, domain,
                    "Morning Feed Ration (" + feedKg + " kg) & Drinker Sanitization",
                    "सुबह का दाना (" + feedKg + " किग्रा) एवं ड्रिंकर स्वच्छता",
                    "Sanitize bell/nipple drinkers and distribute morning ration for " + (req.getCurrentCount() != null ? req.getCurrentCount() : "active") + " birds (FCR: " + (req.getFcr() != null ? req.getFcr() : "1.28") + ").",
                    "ड्रिंकर साफ करें और पक्षियों के लिए सुबह का दाना (" + feedKg + " किग्रा) वितरित करें।",
                    "07:00 AM", "high", "Feeding & Water"));

            list.add(task(ts + 4, batchId, domain,
                    "Litter Raking & Ammonia Ventilation Audit",
                    "लीटर (बिछावन) पलटना एवं अमोनिया वेंटिलेशन जांच",
                    "Rake caked litter near drinkers to keep moisture < 25% and open side curtains for cross-ventilation.",
                    "नमी 25% से कम रखने के लिए ड्रिंकर के पास का बिछावन पलटें और साइड पर्दे खोलकर हवा का प्रवाह बढ़ाएं।",
                    "01:30 PM", "routine", "Biosecurity"));

            list.add(task(ts + 5, batchId, domain,
                    "Evening Mortality Count & Body Weight Sample",
                    "शाम की मृत्यु गणना एवं औसत वज़न नमूना",
                    "Record daily mortalities safely and weigh 20 random birds to track DWG against ICAR-CARI targets.",
                    "दैनिक मृत्यु रिकॉर्ड करें और ICAR-CARI लक्ष्य के अनुसार 20 पक्षियों का औसत वज़न जांचें।",
                    "06:00 PM", "high", "Health & Growth"));
            return list;
        }

        // FISHERIES
        double doMgL = req.getDissolvedOxygen() != null ? req.getDissolvedOxygen() : 6.0;
        double ammonia = req.getAmmoniaMgL() != null ? req.getAmmoniaMgL() : 0.01;
        double feedKg = req.getLatestFeedKg() != null ? req.getLatestFeedKg() : 60.0;

        if (doMgL < 5.0) {
            list.add(task(ts + 1, batchId, domain,
                    "Urgent Oxygenation: Run Aerators & Cut Feed (DO: " + doMgL + " mg/L)",
                    "आपातकालीन ऑक्सीजन प्रबंधन: एरेटर चलाएं (DO: " + doMgL + " mg/L)",
                    "DO is " + doMgL + " mg/L (< 5.0 optimal). Run paddlewheel aerators continuously; suspend all feeding if DO < 3.0 mg/L.",
                    "घुलित ऑक्सीजन " + doMgL + " mg/L है। एरेटर लगातार चलाएं; यदि DO < 3.0 mg/L हो तो दाना तुरंत रोकें।",
                    "05:30 AM", "critical", "Water Quality"));
        } else {
            list.add(task(ts + 1, batchId, domain,
                    "Dawn DO (" + doMgL + " mg/L) & Water Temp Check",
                    "प्रातःकालीन DO (" + doMgL + " mg/L) एवं तापमान जांच",
                    "Verify pre-sunrise Dissolved Oxygen > 5.0 mg/L and Secchi transparency (30–45 cm) for " + batchName + ".",
                    batchName + " के लिए सूर्योदय पूर्व DO (> 5.0 mg/L) और सेकी डिस्क दृश्यता (30–45 सेमी) जांचें।",
                    "06:00 AM", "critical", "Water Quality"));
        }

        if (ammonia > 0.04) {
            list.add(task(ts + 2, batchId, domain,
                    "Ammonia Mitigation: 25% Water Exchange & Zeolite (NH3: " + ammonia + " mg/L)",
                    "अमोनिया नियंत्रण: 25% जल परिवर्तन एवं ज़िओलाइट (NH3: " + ammonia + " mg/L)",
                    "Un-ionized ammonia is elevated (" + ammonia + " mg/L). Exchange 25% surface water and apply zeolite/probiotics.",
                    "अमोनिया स्तर बढ़ा हुआ है (" + ammonia + " mg/L)। 25% पानी बदलें और ज़िओलाइट/प्रोबायोटिक डालें।",
                    "09:30 AM", "critical", "Chemical Telemetry"));
        }

        list.add(task(ts + 3, batchId, domain,
                "Morning Feed Split (50% = " + String.format("%.1f", feedKg * 0.5) + " kg) & Tray Check",
                "सुबह का आहार (50% = " + String.format("%.1f", feedKg * 0.5) + " किग्रा) एवं ट्रे जांच",
                "Distribute 50% of daily floating pellet ration (" + feedKg + " kg total) for " + (req.getSpeciesOrBreed() != null ? req.getSpeciesOrBreed() : "IMC Carp") + ".",
                "दैनिक फ्लोटिंग पैलेट आहार (" + feedKg + " किग्रा) का 50% भाग सुबह डालें और 90 मिनट बाद ट्रे जांचें।",
                "07:30 AM", "high", "Feeding"));

        list.add(task(ts + 4, batchId, domain,
                "Evening Feed Split (50% = " + String.format("%.1f", feedKg * 0.5) + " kg)",
                "सायंकालीन आहार (50% = " + String.format("%.1f", feedKg * 0.5) + " किग्रा)",
                "Broadcast remaining 50% ration before 05:00 PM when pond DO is near peak photosynthesis.",
                "शाम 5:00 बजे से पहले शेष 50% आहार डालें जब तालाब में ऑक्सीजन उच्च स्तर पर हो।",
                "04:30 PM", "high", "Feeding"));

        list.add(task(ts + 5, batchId, domain,
                "Nocturnal Hypoxia Aerator Schedule (02:00 AM – 06:00 AM)",
                "रात्रि हाइपोक्सिया एरेटर अनुसूची (02:00 AM – 06:00 AM)",
                "Arm aerator timer for 02:00 AM – 06:00 AM to prevent midnight oxygen crash in " + batchName + ".",
                batchName + " में रात की ऑक्सीजन कमी रोकने हेतु 02:00 AM – 06:00 AM एरेटर टाइमर सेट करें।",
                "08:00 PM", "routine", "Night Safety"));

        return list;
    }

    private GeneratedTaskDto task(
            long idSeed, String batchId, String domain,
            String titleEn, String titleHi, String descEn, String descHi,
            String time, String priority, String category
    ) {
        return GeneratedTaskDto.builder()
                .id("ai-task-" + idSeed)
                .batchId(batchId)
                .domain(domain)
                .titleEn(titleEn)
                .titleHi(titleHi)
                .descriptionEn(descEn)
                .descriptionHi(descHi)
                .time(time)
                .priority(priority)
                .status("pending")
                .category(category)
                .aiGenerated(true)
                .build();
    }

    private String mapDbPriority(String uiPriority) {
        if ("critical".equalsIgnoreCase(uiPriority)) return "URGENT";
        if ("high".equalsIgnoreCase(uiPriority)) return "HIGH";
        return "MEDIUM";
    }
}
