package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * Common contract for domain-specialized ICAR AI agents.
 */
public interface AiSpecialist {

    String getAgentName();

    String getProtocolName();

    SpecialistResponse advise(ChatQueryDto query);

    @Data
    @Builder
    class SpecialistResponse {
        private String agentName;
        private String protocol;
        private String answer;
        private List<PgVectorKnowledgeRetriever.CitedKnowledge> citations;
        private Stage2VerificationLayer.VerificationResult verification;
    }
}
