package com.agrifarm.modules.ai;

import com.agrifarm.modules.ai.agents.*;
import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.dto.DiagnosisResultDto;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.rag.PromptTemplateManager;
import com.agrifarm.modules.ai.verification.ScientificThresholdMatrix;
import com.agrifarm.modules.ai.verification.Stage2VerificationLayer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiCoreAndVerificationTest {

    private final ScientificThresholdMatrix thresholdMatrix = new ScientificThresholdMatrix();
    private final Stage2VerificationLayer verificationLayer = new Stage2VerificationLayer(thresholdMatrix);

    @Test
    void thresholdMatrixDetectsHypoxiaAndPoultryThiEmergency() {
        ChatQueryDto query = ChatQueryDto.builder()
                .query("Check pond and shed")
                .dissolvedOxygen(2.1)
                .nitriteMgL(0.45)
                .ambientTempC(38.0)
                .relativeHumidity(75.0)
                .build();

        List<ScientificThresholdMatrix.ThresholdBreach> breaches = thresholdMatrix.evaluateTelemetry(query);
        assertEquals(3, breaches.size());
        assertTrue(breaches.stream().allMatch(b -> "CRITICAL".equals(b.getSeverity())));
    }

    @Test
    void stage2VerificationBlocksUnsafeFeedingAndFlagsExcessKmno4() {
        ChatQueryDto query = ChatQueryDto.builder()
                .query("Fish gasping at surface")
                .dissolvedOxygen(1.8)
                .build();

        String unsafeAiOutput = "You can increase feeding and apply KMnO4 at 12 ppm.";
        Stage2VerificationLayer.VerificationResult result = verificationLayer.verifyAdvisory(unsafeAiOutput, query);

        assertFalse(result.isVerified());
        assertFalse(result.getTriggeredOverrides().isEmpty());
        assertTrue(result.getSanitizedResponse().contains("SUSPEND feeding immediately"));
        assertTrue(result.getWarnings().stream().anyMatch(w -> w.contains("KMnO4 dosage 12.0 ppm exceeds")));
    }

    @Test
    void stage2VerificationValidatesDiagnosisResult() {
        DiagnosisResultDto missingCitation = DiagnosisResultDto.builder()
                .detectedCondition("EUS")
                .confidenceScore(0.9)
                .severity("CRITICAL")
                .verifiedRemedy("Apply oxytetracycline")
                .drugWithdrawalPeriodDays(0)
                .icarProtocolCitation("")
                .build();

        DiagnosisResultDto checked = verificationLayer.verifyDiagnosis(missingCitation);
        assertFalse(checked.isVerified());
        assertTrue(checked.getVerificationWarnings().size() >= 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void agentRouterRoutesToCorrectSpecialistAndExecutes() {
        PgVectorKnowledgeRetriever retriever = mock(PgVectorKnowledgeRetriever.class);
        when(retriever.retrieveWithCitations(anyString(), anyString(), any(), anyInt()))
                .thenReturn(List.of(PgVectorKnowledgeRetriever.CitedKnowledge.builder()
                        .content("Apply CIFAX at 1.0 L/ha-m for EUS.")
                        .citationLabel("[ICAR-CIFA.pdf | p.114 | FISHERIES/DISEASE_MANAGEMENT]")
                        .build()));

        ObjectProvider<ChatClient.Builder> emptyProvider = mock(ObjectProvider.class);
        when(emptyProvider.getIfAvailable()).thenReturn(null);

        PromptTemplateManager promptManager = new PromptTemplateManager();
        FisheriesAiSpecialist fish = new FisheriesAiSpecialist(retriever, promptManager, verificationLayer, emptyProvider);
        PoultryAiSpecialist poultry = new PoultryAiSpecialist(retriever, promptManager, verificationLayer, emptyProvider);
        FarmManagementAiSpecialist mgmt = new FarmManagementAiSpecialist(retriever, promptManager, verificationLayer, emptyProvider);

        AgentRouter router = new AgentRouter(fish, poultry, mgmt);

        // Hindi fisheries query
        ChatQueryDto fishQuery = ChatQueryDto.builder()
                .query("मेरे रोहू मछली के गलफड़े लाल हैं")
                .language("hi")
                .build();
        AiSpecialist.SpecialistResponse fishResp = router.routeAndAdvise(fishQuery);
        assertEquals("FisheriesAiSpecialist", fishResp.getAgentName());
        assertEquals("ICAR-CIFA", fishResp.getProtocol());
        assertTrue(fishResp.getAnswer().contains("CIFAX"));

        // Shed context -> Poultry
        ChatQueryDto poultryQuery = ChatQueryDto.builder()
                .query("Vaccination schedule")
                .shedId(UUID.randomUUID())
                .build();
        assertEquals("PoultryAiSpecialist", router.resolveSpecialist(poultryQuery).getAgentName());

        // Economics query -> FarmManagement
        ChatQueryDto mgmtQuery = ChatQueryDto.builder()
                .query("Calculate my cost of production and harvest profit")
                .build();
        assertEquals("FarmManagementAiSpecialist", router.resolveSpecialist(mgmtQuery).getAgentName());
    }
}
