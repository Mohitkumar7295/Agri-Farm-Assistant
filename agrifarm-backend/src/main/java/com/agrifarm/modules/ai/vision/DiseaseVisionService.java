package com.agrifarm.modules.ai.vision;

import com.agrifarm.modules.ai.dto.DiagnosisResultDto;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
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

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Multimodal disease diagnosis service for fish fin/scale/gill lesions and poultry/livestock symptoms.
 * Combines ImagePreProcessor, PgVectorKnowledgeRetriever, Gemini Vision, and Stage2VerificationLayer.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DiseaseVisionService {

    private final ImagePreProcessor imagePreProcessor;
    private final PgVectorKnowledgeRetriever knowledgeRetriever;
    private final Stage2VerificationLayer verificationLayer;
    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;
    private final ObjectMapper objectMapper;

    public DiagnosisResultDto diagnose(MultipartFile file, String entityType, UUID entityId) {
        ImagePreProcessor.ProcessedImage image = imagePreProcessor.preprocess(file);
        String normalizedDomain = StringUtils.hasText(entityType)
                ? entityType.trim().toUpperCase()
                : "FISHERIES";

        String retrievalQuery = "POULTRY".equals(normalizedDomain)
                ? "poultry lesion disease symptoms treatment withdrawal ICAR-CARI"
                : "fish ulcer gill rot fin rot EUS CIFAX treatment ICAR-CIFA";

        List<PgVectorKnowledgeRetriever.CitedKnowledge> protocols =
                knowledgeRetriever.retrieveWithCitations(retrievalQuery, normalizedDomain, null, 3);

        String protocolContext = protocols.isEmpty()
                ? ("POULTRY".equals(normalizedDomain)
                ? "ICAR-CARI Poultry Disease Management Standard"
                : "ICAR-CIFA Freshwater Fisheries Disease Management Manual")
                : protocols.stream()
                        .map(p -> p.getCitationLabel() + " " + p.getContent())
                        .collect(Collectors.joining("\n"));

        DiagnosisResultDto rawDiagnosis = invokeVisionModel(image, normalizedDomain, entityId, protocolContext, protocols);
        return verificationLayer.verifyDiagnosis(rawDiagnosis);
    }

    private DiagnosisResultDto invokeVisionModel(
            ImagePreProcessor.ProcessedImage image,
            String domain,
            UUID entityId,
            String protocolContext,
            List<PgVectorKnowledgeRetriever.CitedKnowledge> protocols
    ) {
        ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
        if (builder != null) {
            try {
                String promptText = """
                        Analyze this %s image (entityId=%s) for visible disease symptoms (lesions, ulcers, fin/gill rot, or poultry distress).
                        Ground your remedy strictly in these ICAR protocols:
                        %s

                        Respond ONLY with raw JSON matching:
                        {"detectedCondition":"...","confidenceScore":0.0,"severity":"LOW|MODERATE|CRITICAL","verifiedRemedy":"...","drugWithdrawalPeriodDays":0,"icarProtocolCitation":"..."}
                        """.formatted(domain, entityId, protocolContext);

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

        String citation = protocols.isEmpty()
                ? ("POULTRY".equals(domain) ? "ICAR-CARI Disease Manual" : "ICAR-CIFA Disease Management Circular")
                : protocols.get(0).getSource();

        return DiagnosisResultDto.builder()
                .detectedCondition("Visual Inspection Pending Live Gemini Key (" + domain + ")")
                .confidenceScore(0.0)
                .severity("MODERATE")
                .verifiedRemedy("Isolate affected stock, check water/shed hygiene, and consult local veterinary/fisheries officer.")
                .drugWithdrawalPeriodDays(0)
                .icarProtocolCitation(citation)
                .build();
    }
}
