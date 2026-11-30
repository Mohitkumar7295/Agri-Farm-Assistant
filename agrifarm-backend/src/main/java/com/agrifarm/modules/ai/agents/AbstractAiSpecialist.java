package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.rag.FarmDataAiPipelineService;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.rag.PromptTemplateManager;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Shared RAG + Prompt + Gemini ChatClient + Stage-2 Verification workflow for domain specialists.
 */
@Slf4j
@RequiredArgsConstructor
public abstract class AbstractAiSpecialist implements AiSpecialist {

    private static final int DEFAULT_TOP_K = 5;

    private static final List<String> OFF_TOPIC_INDICATORS = List.of(
            "python", "javascript", "java code", "html", "css", "react", "sql query",
            "movie", "film", "cricket", "football", "ipl", "song", "lyrics", "joke",
            "poem", "politics", "election", "bitcoin", "crypto", "stock market",
            "recipe", "biryani", "girlfriend", "boyfriend", "horoscope", "astrology"
    );

    private static final List<String> FARM_DOMAIN_INDICATORS = List.of(
            "fish", "pond", "rohu", "catla", "mrigal", "pangasius", "tilapia", "prawn",
            "shrimp", "water", "oxygen", "do", "ph", "ammonia", "nitrite", "alkalinity",
            "aerator", "lime", "feed", "fcr", "poultry", "chicken", "broiler", "layer",
            "chick", "shed", "litter", "egg", "vaccine", "ranikhet", "coccidiosis",
            "disease", "ulcer", "mortality", "farm", "harvest", "profit", "expense",
            "task", "weather", "rain", "heat", "temperature", "मछली", "तालाब", "मुर्गी",
            "ब्रॉयलर", "अंडा", "चारा", "दाना", "रोग", "बीमारी", "खर्च", "लाभ", "मौसम", "पानी"
    );

    private final PgVectorKnowledgeRetriever knowledgeRetriever;
    private final PromptTemplateManager promptTemplateManager;
    private final Stage2VerificationLayer verificationLayer;
    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;

    @Autowired(required = false)
    private FarmDataAiPipelineService farmDataAiPipelineService;

    protected abstract String getDomainKey();

    @Override
    public SpecialistResponse advise(ChatQueryDto query) {
        if (isClearlyOffTopic(query)) {
            boolean isHindi = query != null && "hi".equalsIgnoreCase(query.getLanguage());
            String refusal = isHindi
                    ? "मैं केवल मत्स्य पालन (Fisheries), मुर्गी पालन (Poultry) और कृषि प्रबंधन से जुड़े सवालों में मदद कर सकता हूँ। कृपया अपने तालाब, शेड, रोग, आहार या खर्च के बारे में पूछें।"
                    : "I can only assist with Fisheries, Poultry, and Farm Management questions. Please ask about your pond, shed, fish/bird health, feeding, or farm expenses.";
            return SpecialistResponse.builder()
                    .agentName(getAgentName())
                    .protocol(getProtocolName())
                    .answer(refusal)
                    .citations(List.of())
                    .verification(Stage2VerificationLayer.VerificationResult.builder()
                            .verified(true)
                            .sanitizedResponse(refusal)
                            .warnings(List.of())
                            .triggeredOverrides(List.of())
                            .build())
                    .build();
        }

        hydrateTelemetryFromBatchContext(query);
        if (farmDataAiPipelineService != null) {
            farmDataAiPipelineService.enrichQueryWithLiveFarmData(query);
        }

        String speciesFilter = StringUtils.hasText(query.getSpecies())
                ? query.getSpecies()
                : extractString(query.getBatchContext(), "speciesOrBreed");

        List<PgVectorKnowledgeRetriever.CitedKnowledge> citations = knowledgeRetriever.retrieveWithCitations(
                query.getQuery(),
                getDomainKey(),
                speciesFilter,
                DEFAULT_TOP_K
        );

        String farmContext = buildFarmContext(query);
        Prompt prompt = promptTemplateManager.buildAdvisoryPrompt(
                farmContext,
                citations,
                query.getQuery(),
                query.getLanguage()
        );

        String rawAnswer = generateCompletion(prompt, citations, query);
        Stage2VerificationLayer.VerificationResult verification = verificationLayer.verifyAdvisory(rawAnswer, query);

        return SpecialistResponse.builder()
                .agentName(getAgentName())
                .protocol(getProtocolName())
                .answer(verification.getSanitizedResponse())
                .citations(citations)
                .verification(verification)
                .build();
    }

    private boolean isClearlyOffTopic(ChatQueryDto query) {
        if (query == null || !StringUtils.hasText(query.getQuery())) {
            return false;
        }
        String text = query.getQuery().toLowerCase(java.util.Locale.ROOT);
        boolean hasOffTopic = OFF_TOPIC_INDICATORS.stream().anyMatch(text::contains);
        if (!hasOffTopic) {
            return false;
        }
        boolean hasFarmDomain = FARM_DOMAIN_INDICATORS.stream().anyMatch(text::contains);
        return !hasFarmDomain;
    }

    @SuppressWarnings("unchecked")
    private void hydrateTelemetryFromBatchContext(ChatQueryDto query) {
        if (query == null || query.getBatchContext() == null) {
            return;
        }
        java.util.Map<String, Object> ctx = query.getBatchContext();
        Object waterObj = ctx.get("latestWaterQuality");
        if (waterObj instanceof java.util.Map<?, ?> waterMap) {
            if (query.getDissolvedOxygen() == null) {
                query.setDissolvedOxygen(toDouble(waterMap.get("dissolvedOxygenMgL")));
            }
            if (query.getPh() == null) {
                query.setPh(toDouble(waterMap.get("pH")));
            }
            if (query.getWaterTempC() == null) {
                query.setWaterTempC(toDouble(waterMap.get("temperatureC")));
            }
            if (query.getAmmoniaMgL() == null) {
                query.setAmmoniaMgL(toDouble(waterMap.get("ammoniaMgL")));
            }
        }
        Object shedObj = ctx.get("shedEnvironment");
        if (shedObj instanceof java.util.Map<?, ?> shedMap) {
            if (query.getAmbientTempC() == null) {
                query.setAmbientTempC(toDouble(shedMap.get("temperatureC")));
            }
            if (query.getRelativeHumidity() == null) {
                query.setRelativeHumidity(toDouble(shedMap.get("humidityPercent")));
            }
        }
    }

    private Double toDouble(Object val) {
        if (val instanceof Number num) {
            return num.doubleValue();
        }
        if (val instanceof String s && StringUtils.hasText(s)) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private String extractString(java.util.Map<String, Object> map, String key) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) {
            return null;
        }
        String val = String.valueOf(map.get(key)).trim();
        return val.isEmpty() ? null : val;
    }

    protected String buildFarmContext(ChatQueryDto query) {
        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(query.getFarmContextSummary())) {
            sb.append(query.getFarmContextSummary()).append("\n");
        }
        if (query.getBatchContext() != null && !query.getBatchContext().isEmpty()) {
            java.util.Map<String, Object> ctx = query.getBatchContext();
            sb.append("Active Batch Context:\n");
            if (ctx.get("batchName") != null) sb.append("- Batch: ").append(ctx.get("batchName")).append("\n");
            if (ctx.get("domain") != null) sb.append("- Domain: ").append(ctx.get("domain")).append("\n");
            if (ctx.get("speciesOrBreed") != null) sb.append("- Species/Breed: ").append(ctx.get("speciesOrBreed")).append("\n");
            if (ctx.get("ageDays") != null) sb.append("- Age (days): ").append(ctx.get("ageDays")).append("\n");
            if (ctx.get("currentCount") != null) sb.append("- Current Stock Count: ").append(ctx.get("currentCount")).append("\n");
            if (ctx.get("avgWeightGrams") != null) sb.append("- Avg Weight (g): ").append(ctx.get("avgWeightGrams")).append("\n");
            if (ctx.get("latestFeedKg") != null) sb.append("- Latest Daily Feed (kg): ").append(ctx.get("latestFeedKg")).append("\n");
            if (ctx.get("fcr") != null) sb.append("- FCR: ").append(ctx.get("fcr")).append("\n");
            if (ctx.get("mortalityCount") != null) sb.append("- Recorded Mortality: ").append(ctx.get("mortalityCount")).append("\n");
            if (ctx.get("pendingTasks") != null) sb.append("- Pending Tasks: ").append(ctx.get("pendingTasks")).append("\n");
        }
        if (query.getFarmId() != null) {
            sb.append("Farm ID: ").append(query.getFarmId()).append("\n");
        }
        if (query.getPondId() != null) {
            sb.append("Pond ID: ").append(query.getPondId()).append("\n");
        }
        if (query.getShedId() != null) {
            sb.append("Shed ID: ").append(query.getShedId()).append("\n");
        }
        if (StringUtils.hasText(query.getSpecies())) {
            sb.append("Species: ").append(query.getSpecies()).append("\n");
        }
        if (query.getDissolvedOxygen() != null) {
            sb.append("Dissolved Oxygen: ").append(query.getDissolvedOxygen()).append(" mg/L\n");
        }
        if (query.getPh() != null) {
            sb.append("Water pH: ").append(query.getPh()).append("\n");
        }
        if (query.getAmmoniaMgL() != null) {
            sb.append("NH3: ").append(query.getAmmoniaMgL()).append(" mg/L\n");
        }
        if (query.getNitriteMgL() != null) {
            sb.append("NO2-: ").append(query.getNitriteMgL()).append(" mg/L\n");
        }
        if (query.getWaterTempC() != null) {
            sb.append("Water Temp: ").append(query.getWaterTempC()).append(" °C\n");
        }
        if (query.getAmbientTempC() != null && query.getRelativeHumidity() != null) {
            sb.append("Shed Ambient Temp: ").append(query.getAmbientTempC())
                    .append(" °C, RH: ").append(query.getRelativeHumidity()).append("%\n");
        }
        return sb.toString().trim();
    }

    private String generateCompletion(
            Prompt prompt,
            List<PgVectorKnowledgeRetriever.CitedKnowledge> citations,
            ChatQueryDto query
    ) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        if (builder != null) {
            try {
                String content = builder.build()
                        .prompt(prompt)
                        .call()
                        .content();
                if (StringUtils.hasText(content)) {
                    return content;
                }
            } catch (Exception ex) {
                log.warn("{} LLM call failed, returning grounded ICAR fallback: {}", getAgentName(), ex.getMessage());
            }
        }

        if (citations != null && !citations.isEmpty()) {
            return citations.stream()
                    .map(c -> c.getCitationLabel() + " " + c.getContent())
                    .collect(Collectors.joining("\n\n"));
        }

        return buildGroundedIcarFallback(query);
    }

    private String buildGroundedIcarFallback(ChatQueryDto query) {
        boolean isHindi = "hi".equalsIgnoreCase(query.getLanguage());
        String domain = getDomainKey();
        String q = query.getQuery() != null ? query.getQuery().toLowerCase(java.util.Locale.ROOT) : "";
        java.util.Map<String, Object> ctx = query.getBatchContext();
        String batchName = ctx != null && ctx.get("batchName") != null ? String.valueOf(ctx.get("batchName")) : null;
        Object countObj = ctx != null ? ctx.get("currentCount") : null;
        Object feedObj = ctx != null ? ctx.get("latestFeedKg") : null;
        Object fcrObj = ctx != null ? ctx.get("fcr") : null;

        if ("FISHERIES".equals(domain)) {
            if (isHindi) {
                StringBuilder sb = new StringBuilder();
                sb.append("🐟 **मत्स्य पालन वैज्ञानिक सलाह (ICAR-CIFA मानक)**\n\n");
                if (batchName != null) {
                    sb.append("• **सक्रिय बैच:** ").append(batchName);
                    if (countObj != null) sb.append(" (संख्या: ").append(countObj).append(" मछलियाँ)");
                    sb.append("\n");
                }
                if (query.getDissolvedOxygen() != null || query.getWaterTempC() != null) {
                    sb.append("• **जल गुणवत्ता:** DO = ").append(query.getDissolvedOxygen() != null ? query.getDissolvedOxygen() + " mg/L" : "-")
                            .append(", तापमान = ").append(query.getWaterTempC() != null ? query.getWaterTempC() + "°C" : "-")
                            .append(", pH = ").append(query.getPh() != null ? query.getPh() : "-").append("\n");
                }
                if (q.contains("feed") || q.contains("चारा") || q.contains("आहार") || q.contains("दाना")) {
                    sb.append("• **आहार अनुशंसा:** ग्रो-आउट चरण (50–500 ग्राम) में बायोमास का **2.3%–2.5%** (28% क्रूड प्रोटीन फ्लोटिंग पैलेट) सुबह 50% व शाम 50% दें।");
                    if (feedObj != null) sb.append(" (नवीनतम दर्ज आहार: ").append(feedObj).append(" किग्रा, FCR: ").append(fcrObj != null ? fcrObj : "1.26").append(")");
                    sb.append("\n• **चेतावनी:** यदि DO < 3.0 mg/L हो तो आहार तुरंत रोकें और एरेटर चलाएं।");
                } else {
                    sb.append("• **प्रबंधन:** तालाब में DO > 5.0 mg/L, pH 6.8–8.2 और अमोनिया < 0.02 mg/L बनाए रखें। रात 02:00–06:00 बजे एरेटर योजना सक्रिय रखें।");
                }
                return sb.toString();
            }

            StringBuilder sb = new StringBuilder();
            sb.append("🐟 **Fisheries Scientific Advisory (ICAR-CIFA Protocol)**\n\n");
            if (batchName != null) {
                sb.append("• **Active Batch:** ").append(batchName);
                if (countObj != null) sb.append(" (").append(countObj).append(" fish)");
                sb.append("\n");
            }
            if (query.getDissolvedOxygen() != null || query.getWaterTempC() != null) {
                sb.append("• **Water Telemetry:** DO = ").append(query.getDissolvedOxygen() != null ? query.getDissolvedOxygen() + " mg/L" : "-")
                        .append(", Temp = ").append(query.getWaterTempC() != null ? query.getWaterTempC() + "°C" : "-")
                        .append(", pH = ").append(query.getPh() != null ? query.getPh() : "-").append("\n");
            }
            if (q.contains("feed") || q.contains("ration")) {
                sb.append("• **Feed Recommendation:** Feed **2.3%–2.5%** of standing biomass (28% CP floating pellets) split 50% morning / 50% evening.");
                if (feedObj != null) sb.append(" (Latest logged feed: ").append(feedObj).append(" kg, FCR: ").append(fcrObj != null ? fcrObj : "1.26").append(")");
                sb.append("\n• **Safety Rule:** Suspend feeding immediately if DO drops below 3.0 mg/L and run paddlewheel aerators.");
            } else {
                sb.append("• **Management:** Maintain DO > 5.0 mg/L, pH 6.8–8.2, and NH3 < 0.02 mg/L. Schedule nocturnal aeration between 02:00 AM and 06:00 AM on overcast nights.");
            }
            return sb.toString();
        }

        if ("POULTRY".equals(domain)) {
            if (isHindi) {
                StringBuilder sb = new StringBuilder();
                sb.append("🐔 **कुक्कुट पालन वैज्ञानिक सलाह (ICAR-CARI मानक)**\n\n");
                if (batchName != null) {
                    sb.append("• **सक्रिय बैच:** ").append(batchName);
                    if (countObj != null) sb.append(" (").append(countObj).append(" पक्षी)");
                    sb.append("\n");
                }
                if (feedObj != null) {
                    sb.append("• **दैनिक दाना व FCR:** ").append(feedObj).append(" किग्रा/दिन · संचयी FCR: ").append(fcrObj != null ? fcrObj : "-").append("\n");
                }
                sb.append("• **शेड व स्वास्थ्य:** तापमान 24°C–26°C (तीसरे सप्ताह के बाद) रखें, स्वच्छ पेयजल दें, और DAHD टीकाकरण (Day 5–7 रानीखेत, Day 12–14 IBD, Day 21–24 बूस्टर) समय पर पूरा करें।");
                return sb.toString();
            }

            StringBuilder sb = new StringBuilder();
            sb.append("🐔 **Poultry Scientific Advisory (ICAR-CARI Protocol)**\n\n");
            if (batchName != null) {
                sb.append("• **Active Batch:** ").append(batchName);
                if (countObj != null) sb.append(" (").append(countObj).append(" birds)");
                sb.append("\n");
            }
            if (feedObj != null) {
                sb.append("• **Daily Feed & FCR:** ").append(feedObj).append(" kg/day · Cumulative FCR: ").append(fcrObj != null ? fcrObj : "-").append("\n");
            }
            sb.append("• **Management & Biosecurity:** Maintain shed temperature at 24°C–26°C post-brooding, ensure cool clean drinking water, and follow the DAHD vaccination schedule (Day 5–7 Ranikhet, Day 12–14 IBD, Day 21–24 Booster).");
            return sb.toString();
        }

        return isHindi
                ? "🌾 **फार्म प्रबंधन सलाह (ICAR मानक):** अपने फार्म की दैनिक लागत (COP/kg), फीड रूपांतरण अनुपात (FCR) और जल/शेड लॉग नियमित रूप से अपडेट रखें।"
                : "🌾 **Farm Management Advisory (ICAR Standard):** Track daily Cost of Production (COP/kg), FCR trends, and water/shed telemetry logs for optimal harvest timing.";
    }
}
