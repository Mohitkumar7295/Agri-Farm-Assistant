package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.rag.PromptTemplateManager;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Specialist agent grounded in ICAR-CIFA freshwater aquaculture protocols.
 */
@Service
public class FisheriesAiSpecialist extends AbstractAiSpecialist {

    public FisheriesAiSpecialist(
            PgVectorKnowledgeRetriever knowledgeRetriever,
            PromptTemplateManager promptTemplateManager,
            Stage2VerificationLayer verificationLayer,
            ObjectProvider<ChatClient.Builder> chatClientBuilderProvider
    ) {
        super(knowledgeRetriever, promptTemplateManager, verificationLayer, chatClientBuilderProvider);
    }

    @Override
    public String getAgentName() {
        return "FisheriesAiSpecialist";
    }

    @Override
    public String getProtocolName() {
        return "ICAR-CIFA";
    }

    @Override
    protected String getDomainKey() {
        return "FISHERIES";
    }
}
