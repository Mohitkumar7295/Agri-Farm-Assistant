package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.rag.PromptTemplateManager;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Specialist agent grounded in ICAR-CARI & DAHD poultry standards.
 */
@Service
public class PoultryAiSpecialist extends AbstractAiSpecialist {

    public PoultryAiSpecialist(
            PgVectorKnowledgeRetriever knowledgeRetriever,
            PromptTemplateManager promptTemplateManager,
            Stage2VerificationLayer verificationLayer,
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider
    ) {
        super(knowledgeRetriever, promptTemplateManager, verificationLayer, chatClientBuilderProvider);
    }

    @Override
    public String getAgentName() {
        return "PoultryAiSpecialist";
    }

    @Override
    public String getProtocolName() {
        return "ICAR-CARI";
    }

    @Override
    protected String getDomainKey() {
        return "POULTRY";
    }
}
