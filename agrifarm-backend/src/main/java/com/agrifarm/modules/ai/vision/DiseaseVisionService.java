package com.agrifarm.modules.ai.vision;

import com.agrifarm.config.TenantContextHolder;
import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.dto.DiagnosisResultDto;
import com.agrifarm.modules.ai.rag.FarmDataAiPipelineService;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import com.agrifarm.modules.media.model.MediaHistory;
import com.agrifarm.modules.media.service.SupabaseStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Multimodal disease diagnosis service for fish fin/scale/gill lesions and poultry/livestock symptoms.
 * Combines ImagePreProcessor, FarmDataAiPipelineService, PgVectorKnowledgeRetriever,
 * Gemini Vision, Supabase Storage (optional), and Stage2VerificationLayer.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DiseaseVisionService {

    private final ImagePreProcessor imagePreProcessor;
    private final PgVectorKnowledgeRetriever knowledgeRetriever;
    private final Stage2VerificationLayer verificationLayer;
    private final FarmDataAiPipelineService farmDataAiPipelineService;
    private final ObjectProvider<SupabaseStorageService> supabaseStorageServiceProvider;
    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DiagnosisResultDto diagnose(MultipartFile file, String entityType, UUID entityId) {
        return diagnose(file, entityType, entityId, null, "en");
    }

    public DiagnosisResultDto diagnose(
            MultipartFile file,
            String entityType,
            UUID entityId,
            String notes,
            String language
    ) {
        ImagePreProcessor.ProcessedImage image = imagePreProcessor.preprocess(file);
        String normalizedDomain = StringUtils.hasText(entityType)
                ? entityType.trim().toUpperCase()
                : "FISHERIES";
        boolean isPoultry = "POULTRY".equals(normalizedDomain);
        String normalizedLang = "hi".equalsIgnoreCase(language) ? "hi" : "en";
        String agentName = isPoultry ? "PoultryAiSpecialist" : "FisheriesAiSpecialist";

        String imageUrl = tryStoreImage(file, normalizedDomain, entityId);
        String liveFarmContext = buildFarmContext(normalizedDomain, entityId);

        String baseQuery = isPoultry
                ? "poultry lesion disease symptoms coccidiosis CRD Newcastle treatment biosecurity withdrawal ICAR-CARI"
                : "fish ulcer gill rot fin rot EUS dropsy argulus CIFAX treatment precaution ICAR-CIFA";
        String retrievalQuery = StringUtils.hasText(notes) ? baseQuery + " " + notes.trim() : baseQuery;

        List<PgVectorKnowledgeRetriever.CitedKnowledge> protocols =
                knowledgeRetriever.retrieveWithCitations(retrievalQuery, normalizedDomain, null, 5);

        String protocolContext = protocols.isEmpty()
                ? (isPoultry
                ? "ICAR-CARI Poultry Disease Management Standard"
                : "ICAR-CIFA Freshwater Fisheries Disease Management Manual")
                : protocols.stream()
                        .map(p -> p.getCitationLabel() + " " + p.getContent())
                        .collect(Collectors.joining("\n"));

        DiagnosisResultDto rawDiagnosis = invokeVisionModel(
                image, normalizedDomain, entityId, notes, normalizedLang, liveFarmContext, protocolContext, protocols);

        // Enrich RAG citations with condition-specific protocol lookup if a disease was detected
        Set<String> citationSet = new LinkedHashSet<>();
        protocols.forEach(p -> citationSet.add(p.getCitationLabel()));
        if (StringUtils.hasText(rawDiagnosis.getDetectedCondition())
                && !rawDiagnosis.getDetectedCondition().startsWith("Visual Inspection Pending")) {
            List<PgVectorKnowledgeRetriever.CitedKnowledge> targetedProtocols =
                    knowledgeRetriever.retrieveWithCitations(
                            rawDiagnosis.getDetectedCondition() + " precaution treatment",
                            normalizedDomain,
                            null,
                            3);
            targetedProtocols.forEach(p -> citationSet.add(p.getCitationLabel()));
        }

        rawDiagnosis.setAgentName(agentName);
        rawDiagnosis.setDomain(normalizedDomain);
        rawDiagnosis.setLanguage(normalizedLang);
        rawDiagnosis.setImageUrl(imageUrl);
        rawDiagnosis.setRagCitations(new ArrayList<>(citationSet));

        return verificationLayer.verifyDiagnosis(rawDiagnosis);
    }

    private String tryStoreImage(MultipartFile file, String domain, UUID entityId) {
        SupabaseStorageService storageService = supabaseStorageServiceProvider.getIfAvailable();
        UUID userId = TenantContextHolder.getTenantId();
        if (storageService == null || userId == null) {
            return null;
        }
        try {
            UUID targetId = entityId != null ? entityId : userId;
            MediaHistory saved = storageService.uploadMedia(file, domain + "_DISEASE_SCAN", targetId);
            return saved != null ? saved.getSignedUrl() : null;
        } catch (Exception ex) {
            log.debug("Optional Supabase image storage skipped for disease scan: {}", ex.getMessage());
            return null;
        }
    }

    private String buildFarmContext(String domain, UUID entityId) {
        UUID userId = TenantContextHolder.getTenantId();
        if (userId == null) {
            return "";
        }
        try {
            ChatQueryDto.ChatQueryDtoBuilder probe = ChatQueryDto.builder()
                    .query("disease scan")
                    .domain(domain);
            if ("POULTRY".equals(domain) && entityId != null) {
                probe.shedId(entityId);
            } else if (entityId != null) {
                probe.pondId(entityId);
            }
            return farmDataAiPipelineService.buildLiveFarmContextSummary(userId, probe.build());
        } catch (Exception ex) {
            log.debug("Could not load live farm context for vision scan: {}", ex.getMessage());
            return "";
        }
    }

    private DiagnosisResultDto invokeVisionModel(
            ImagePreProcessor.ProcessedImage image,
            String domain,
            UUID entityId,
            String notes,
            String language,
            String liveFarmContext,
            String protocolContext,
            List<PgVectorKnowledgeRetriever.CitedKnowledge> protocols
    ) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        String languageInstruction = "hi".equals(language)
                ? "Write detectedCondition, observedSymptoms, precautions, treatmentSteps, and verifiedRemedy in natural, clear Hindi (Devanagari script) suitable for Indian farmers."
                : "Write detectedCondition, observedSymptoms, precautions, treatmentSteps, and verifiedRemedy in clear, practical English.";

        if (builder != null) {
            try {
                String promptText = """
                        You are an expert ICAR-%s veterinary & aquaculture disease diagnostician.
                        Analyze this %s photo (entityId=%s) carefully for visible disease symptoms (ulcers, lesions, fin/gill rot, fungal patches, parasites, poultry respiratory/comb/feather/droppings abnormalities).
                        Farmer's additional symptom notes: %s
                        Live Farm Telemetry Context:
                        %s

                        Ground your diagnosis, precautions, and step-by-step fix strictly in these ICAR protocols:
                        %s

                        %s

                        Respond ONLY with raw JSON (no markdown fences) matching this exact structure:
                        {
                          "detectedCondition": "...",
                          "confidenceScore": 0.85,
                          "severity": "LOW|MODERATE|CRITICAL",
                          "observedSymptoms": ["symptom 1", "symptom 2"],
                          "precautions": ["precaution 1", "precaution 2", "precaution 3"],
                          "treatmentSteps": ["Step 1: ...", "Step 2: ...", "Step 3: ..."],
                          "verifiedRemedy": "Concise 1-2 sentence summary of the primary ICAR-verified treatment",
                          "drugWithdrawalPeriodDays": 0,
                          "icarProtocolCitation": "Exact ICAR manual/protocol source"
                        }
                        """.formatted(
                        "POULTRY".equals(domain) ? "CARI" : "CIFA",
                        domain,
                        entityId != null ? entityId : "general",
                        StringUtils.hasText(notes) ? notes.trim() : "None provided",
                        StringUtils.hasText(liveFarmContext) ? liveFarmContext : "No live sensor data attached",
                        protocolContext,
                        languageInstruction
                );

                Media media = new Media(image.getMimeType(), new ByteArrayResource(image.getBytes()));
                String json = builder.build()
                        .prompt()
                        .user(u -> u.text(promptText).media(media))
                        .call()
                        .content();

                if (StringUtils.hasText(json)) {
                    String cleaned = json.replaceAll("(?s)```json|```", "").trim();
                    return objectMapper.readValue(cleaned, DiagnosisResultDto.class);
                }
            } catch (Exception ex) {
                log.warn("Gemini vision call failed, returning grounded ICAR fallback: {}", ex.getMessage());
            }
        }

        return buildGroundedFallback(domain, language, protocols);
    }

    private DiagnosisResultDto buildGroundedFallback(
            String domain,
            String language,
            List<PgVectorKnowledgeRetriever.CitedKnowledge> protocols
    ) {
        boolean isPoultry = "POULTRY".equals(domain);
        boolean isHindi = "hi".equals(language);
        String citation = protocols.isEmpty()
                ? (isPoultry ? "ICAR-CARI Disease Manual" : "ICAR-CIFA Disease Management Circular")
                : protocols.get(0).getSource();

        if (isHindi) {
            return DiagnosisResultDto.builder()
                    .detectedCondition(isPoultry
                            ? "प्रारंभिक पोल्ट्री स्वास्थ्य जांच (लाइव AI विज़न प्रतीक्षारत)"
                            : "प्रारंभिक मत्स्य स्वास्थ्य जांच (लाइव AI विज़न प्रतीक्षारत)")
                    .confidenceScore(0.45)
                    .severity("MODERATE")
                    .observedSymptoms(isPoultry
                            ? List.of("पंखों का रूखापन या सुस्ती", "आहार और पानी की खपत में कमी की जांच करें")
                            : List.of("शरीर या गलफड़ों पर घाव/लाल धब्बे की जांच करें", "सतह पर तैरने या कम भूख की निगरानी करें"))
                    .precautions(isPoultry
                            ? List.of(
                                    "संक्रमित पक्षियों को तुरंत अलग आइसोलेशन बाड़े में रखें।",
                                    "शेड में स्वच्छ हवा (वेंटिलेशन) और सूखा बिछावन (लिटर) बनाए रखें।",
                                    "दाना-पानी के बर्तनों को कीटाणुरहित करें और बाहरी प्रवेश रोकें।")
                            : List.of(
                                    "संक्रमित मछलियों को तुरंत अलग क्वारंटाइन टैंक में रखें।",
                                    "तालाब में जल विनिमय (20-30%) करें और घुलित ऑक्सीजन (DO > 5 mg/L) बनाए रखें।",
                                    "जाल और उपकरणों को उपयोग के बाद पोटेशियम परमैंगनेट घोल से साफ करें।"))
                    .treatmentSteps(isPoultry
                            ? List.of(
                                    "चरण 1: बीमार पक्षियों को अलग करें और अमोनिया/नमी की जांच करें।",
                                    "चरण 2: पीने के पानी में इलेक्ट्रोलाइट्स व विटामिन सप्लीमेंट दें।",
                                    "चरण 3: 24 घंटे में सुधार न होने पर नजदीकी पशु चिकित्सक से ICAR-CARI प्रोटोकॉल अनुसार परामर्श लें।")
                            : List.of(
                                    "चरण 1: तुरंत 20-30% ताजा पानी बदलें और एरेटर चलाएं।",
                                    "चरण 2: ICAR-CIFA मानक अनुसार पानी की pH (7.5-8.5) और अमोनिया जांचकर चूना/पोटेशियम परमैंगनेट (2-3 ppm) उपयोग करें।",
                                    "चरण 3: घाव या EUS दिखने पर 2-3 दिनों के लिए फीडिंग कम करें और मत्स्य विशेषज्ञ से CIFAX खुराक की पुष्टि करें।"))
                    .verifiedRemedy(isPoultry
                            ? "संक्रमित पक्षियों को अलग करें, शेड की स्वच्छता व वेंटिलेशन सुधारें और पशु चिकित्सक से संपर्क करें।"
                            : "तुरंत जल गुणवत्ता (DO, pH, अमोनिया) जांचें, संक्रमित मछली को अलग करें और ICAR-CIFA प्रोटोकॉल अपनाएं।")
                    .drugWithdrawalPeriodDays(0)
                    .icarProtocolCitation(citation)
                    .build();
        }

        return DiagnosisResultDto.builder()
                .detectedCondition(isPoultry
                        ? "Preliminary Poultry Health Screen (Live Vision Fallback)"
                        : "Preliminary Fisheries Health Screen (Live Vision Fallback)")
                .confidenceScore(0.45)
                .severity("MODERATE")
                .observedSymptoms(isPoultry
                        ? List.of("Inspect comb, eyes, feathers, and droppings for lesions or lethargy", "Monitor feed and water intake drop")
                        : List.of("Inspect body, fins, and gills for ulcers, redness, or cotton-like fungal growth", "Check for surface gasping or erratic swimming"))
                .precautions(isPoultry
                        ? List.of(
                                "Immediately isolate symptomatic birds in a separate quarantine pen.",
                                "Maintain dry litter and proper shed ventilation to keep ammonia < 25 ppm.",
                                "Disinfect drinkers, feeders, and restrict visitor entry into the shed.")
                        : List.of(
                                "Isolate severely affected fish and remove any mortalities promptly.",
                                "Perform 20-30% fresh water exchange and run aerators to keep DO > 5.0 mg/L.",
                                "Sanitize nets and buckets with mild potassium permanganate solution between ponds."))
                .treatmentSteps(isPoultry
                        ? List.of(
                                "Step 1: Separate affected birds and inspect litter moisture and shed temperature.",
                                "Step 2: Provide clean water with electrolytes/vitamins to reduce stress.",
                                "Step 3: Consult your local veterinary officer before administering antibiotics per ICAR-CARI guidelines.")
                        : List.of(
                                "Step 1: Test pond DO, pH (7.5-8.5), and unionized ammonia immediately.",
                                "Step 2: Apply ICAR-CIFA recommended water sanitation (e.g., agricultural lime or 2-3 ppm KMnO4 bath if ectoparasites/ulcers are present).",
                                "Step 3: Reduce feeding by 50% for 48 hours and confirm CIFAX or medicated feed dosage with a fisheries officer."))
                .verifiedRemedy(isPoultry
                        ? "Isolate affected birds, improve shed ventilation/litter hygiene, and consult a veterinary officer."
                        : "Check pond water quality (DO, pH, ammonia), isolate affected stock, and follow ICAR-CIFA sanitation protocol.")
                .drugWithdrawalPeriodDays(0)
                .icarProtocolCitation(citation)
                .build();
    }
}
