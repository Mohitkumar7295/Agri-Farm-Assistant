package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.rag.PromptTemplateManager;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Specialist agent for farm economics, FCR optimization, harvest scheduling, and integrated farms.
 */
@Service
public class FarmManagementAiSpecialist extends AbstractAiSpecialist {

    public FarmManagementAiSpecialist(
            PgVectorKnowledgeRetriever knowledgeRetriever,
            PromptTemplateManager promptTemplateManager,
            Stage2VerificationLayer verificationLayer,
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider
    ) {
        super(knowledgeRetriever, promptTemplateManager, verificationLayer, chatClientBuilderProvider);
    }

    @Override
    public String getAgentName() {
        return "FarmManagementAiSpecialist";
    }

    @Override
    public String getProtocolName() {
        return "ICAR-INTEGRATED";
    }

    @Override
    protected String getDomainKey() {
        return "ALL";
    }
}
