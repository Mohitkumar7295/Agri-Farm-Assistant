package com.agrifarm.modules.ai.rag;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Merges live farm context, retrieved ICAR-CIFA / ICAR-CARI protocol chunks (with citations),
 * and the farmer's query into a grounded Spring AI Prompt.
 */
@Component
public class PromptTemplateManager {

    private static final String SYSTEM_TEMPLATE = """
            You are AgriFarmAssistant, a scientific agricultural advisory specialist grounded in ICAR-CIFA (fisheries) and ICAR-CARI (poultry) protocols.
            Rules:
            1. Base all clinical, water-quality, feeding, and dosage recommendations strictly on the Retrieved ICAR Protocols below and verified farm telemetry.
            2. Always include inline source citations using the exact citation labels provided (e.g., [ICAR-CIFA.pdf | p.12 | FISHERIES/WATER_QUALITY]).
            3. If the retrieved protocols do not cover a requested chemical dosage or treatment, state that clearly instead of guessing.
            4. You MUST respond strictly in %s. If %s is Hindi (Devanagari), write the entire response, headings, bullet points, and recommendations in natural, clear Devanagari Hindi (हिन्दी).
            """;

    /**
     * Builds a Spring AI Prompt combining system instructions, farm context, cited ICAR protocols, and user query.
     *
     * @param farmContext        serialized summary of the user's farm, pond/shed telemetry, and active batch
     * @param retrievedKnowledge cited chunks returned by PgVectorKnowledgeRetriever
     * @param userQuery          farmer's question
     * @param language           target response language code ("en" or "hi")
     * @return grounded Spring AI Prompt ready for ChatClient / ChatModel
     */
    public Prompt buildAdvisoryPrompt(
            String farmContext,
            List<PgVectorKnowledgeRetriever.CitedKnowledge> retrievedKnowledge,
            String userQuery,
            String language
    ) {
        String targetLanguage = "hi".equalsIgnoreCase(language) ? "Hindi (Devanagari)" : "English";
        Message systemMessage = new SystemMessage(String.format(SYSTEM_TEMPLATE, targetLanguage, targetLanguage));

        String formattedContext = StringUtils.hasText(farmContext)
                ? farmContext.trim()
                : "No live farm telemetry provided.";

        String formattedProtocols = (retrievedKnowledge == null || retrievedKnowledge.isEmpty())
                ? "No matching ICAR protocol chunks retrieved."
                : retrievedKnowledge.stream()
                        .map(k -> k.getCitationLabel() + "\n" + k.getContent())
                        .collect(Collectors.joining("\n\n---\n\n"));

        String userPayload = """
                ### Farm Context & Telemetry
                %s

                ### Retrieved ICAR Protocols (Cite Sources)
                %s

                ### Farmer Query
                %s
                """.formatted(formattedContext, formattedProtocols, userQuery != null ? userQuery.trim() : "");

        Message userMessage = new UserMessage(userPayload);
        return new Prompt(List.of(systemMessage, userMessage));
    }
}
