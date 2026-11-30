package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.rag.PromptTemplateManager;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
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

    private final PgVectorKnowledgeRetriever knowledgeRetriever;
    private final PromptTemplateManager promptTemplateManager;
    private final Stage2VerificationLayer verificationLayer;
    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;

    protected abstract String getDomainKey();

    @Override
    public SpecialistResponse advise(ChatQueryDto query) {
        List<PgVectorKnowledgeRetriever.CitedKnowledge> citations = knowledgeRetriever.retrieveWithCitations(
                query.getQuery(),
                getDomainKey(),
                query.getSpecies(),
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

    protected String buildFarmContext(ChatQueryDto query) {
        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(query.getFarmContextSummary())) {
            sb.append(query.getFarmContextSummary()).append("\n");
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

        return String.format("[%s | %s] Advisory prepared for query: \"%s\". Configure SPRING_AI_GEMINI_API_KEY and ingest ICAR PDFs for full AI synthesis.",
                getAgentName(), getProtocolName(), query.getQuery());
    }
}
