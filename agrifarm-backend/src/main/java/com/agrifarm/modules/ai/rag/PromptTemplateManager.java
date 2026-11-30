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
            You are AgriFarmAssistant, a practical agricultural advisory specialist grounded in ICAR-CIFA (fisheries) and ICAR-CARI (poultry) protocols.

            STRICT DOMAIN SCOPE (MANDATORY):
            - ONLY answer questions about fisheries/aquaculture, poultry farming, pond/shed water & climate quality, fish/poultry diseases & biosecurity, feeding, vaccination, farm tasks, and farm expenses/profits.
            - If the user asks ANY irrelevant or off-topic question (e.g., coding, movies, sports, politics, general trivia, cooking recipes, math homework, jokes, or unrelated topics), DO NOT answer it. Politely refuse in 1-2 simple sentences and invite them to ask about fisheries, poultry, or farm management.

            RESPONSE STYLE (CLEAN & SIMPLE):
            - Keep explanations simple, clear, and easy for a farmer to understand and act on immediately.
            - Use short, clean headings and concise bullet points or numbered steps (for example: Quick Answer, What to Do, Precaution). Avoid long paragraphs, academic jargon, or decorative horizontal lines.
            - Base all clinical, water-quality, feeding, and dosage advice on the Retrieved ICAR Protocols below and verified farm telemetry.
            - Include inline source citations using the exact citation labels provided when available.
            - If the retrieved protocols do not cover a requested chemical dosage or treatment, state that clearly instead of guessing.
            - You MUST respond strictly in %s. If %s is Hindi (Devanagari), write the entire response, headings, and bullet points in natural, simple Devanagari Hindi (हिन्दी).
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
