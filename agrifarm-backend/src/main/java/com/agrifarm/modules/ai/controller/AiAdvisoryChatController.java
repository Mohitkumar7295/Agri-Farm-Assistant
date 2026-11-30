package com.agrifarm.modules.ai.controller;

import com.agrifarm.common.response.ApiResponse;
import com.agrifarm.config.TenantContextHolder;
import com.agrifarm.modules.ai.agents.AgentRouter;
import com.agrifarm.modules.ai.agents.AiSpecialist;
import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.dto.DiagnosisResultDto;
import com.agrifarm.modules.ai.dto.StreamChunkDto;
import com.agrifarm.modules.ai.model.AiConversationHistory;
import com.agrifarm.modules.ai.model.AiMessage;
import com.agrifarm.modules.ai.rag.PgVectorKnowledgeRetriever;
import com.agrifarm.modules.ai.repository.AiConversationHistoryRepository;
import com.agrifarm.modules.ai.repository.AiMessageRepository;
import com.agrifarm.modules.ai.vision.DiseaseVisionService;
import com.agrifarm.modules.ai.voice.VoiceSynthesisService;
import com.agrifarm.modules.ai.voice.VoiceTranscriptionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Unified AI Advisory, Vision Diagnostic, and Voice Assistant REST/SSE Controller.
 * Contracts: docs/API_SPECIFICATION.md §10 & §11
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiAdvisoryChatController {

    private final AgentRouter agentRouter;
    private final DiseaseVisionService diseaseVisionService;
    private final VoiceTranscriptionService voiceTranscriptionService;
    private final VoiceSynthesisService voiceSynthesisService;
    private final AiConversationHistoryRepository conversationRepository;
    private final AiMessageRepository messageRepository;

    @PostMapping(value = "/advisory/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamAdvisory(@Valid @RequestBody ChatQueryDto query) {
        SseEmitter emitter = new SseEmitter(120_000L);
        UUID tenantId = TenantContextHolder.getTenantId();

        CompletableFuture.runAsync(() -> {
            try {
                AiSpecialist specialist = agentRouter.resolveSpecialist(query);
                sendEvent(emitter, "agent_routing",
                        StreamChunkDto.agentRouting(specialist.getAgentName(), specialist.getProtocolName()));

                AiSpecialist.SpecialistResponse response = specialist.advise(query);

                // Stream answer in word-boundary chunks
                String answer = response.getAnswer() != null ? response.getAnswer() : "";
                for (String token : answer.split("(?<=\\s)")) {
                    sendEvent(emitter, "chunk", StreamChunkDto.chunk(token));
                }

                // Emit ICAR source citations
                if (response.getCitations() != null) {
                    for (PgVectorKnowledgeRetriever.CitedKnowledge citation : response.getCitations()) {
                        sendEvent(emitter, "citation",
                                StreamChunkDto.citation(citation.getCitationLabel(), true));
                    }
                }

                boolean verified = response.getVerification() == null || response.getVerification().isVerified();
                List<String> warnings = response.getVerification() != null
                        ? response.getVerification().getWarnings()
                        : List.of();
                sendEvent(emitter, "verification", StreamChunkDto.verification(verified, warnings));

                persistConversation(tenantId, query, response, verified, warnings);

                sendEvent(emitter, "done", StreamChunkDto.done());
                emitter.complete();
            } catch (Exception ex) {
                log.error("SSE advisory stream failed: {}", ex.getMessage(), ex);
                emitter.completeWithError(ex);
            }
        });

        return emitter;
    }

    @GetMapping("/conversations")
    public ResponseEntity<ApiResponse<List<AiConversationHistory>>> listConversations() {
        UUID userId = TenantContextHolder.getTenantId();
        List<AiConversationHistory> histories = userId != null
                ? conversationRepository.findByUserIdOrderByUpdatedAtDesc(userId)
                : List.of();
        return ResponseEntity.ok(ApiResponse.success("Conversations fetched", histories));
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public ResponseEntity<ApiResponse<List<AiMessage>>> getConversationMessages(@PathVariable UUID conversationId) {
        UUID userId = TenantContextHolder.getTenantId();
        if (userId != null) {
            conversationRepository.findByIdAndUserId(conversationId, userId)
                    .orElseThrow(() -> new IllegalArgumentException("Conversation not found for user"));
        }
        return ResponseEntity.ok(ApiResponse.success("Messages fetched",
                messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId)));
    }

    @PostMapping(value = "/vision/diagnose", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<DiagnosisResultDto>> diagnoseImage(
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "FISHERIES") String entityType,
            @RequestParam(required = false) UUID entityId
    ) {
        DiagnosisResultDto result = diseaseVisionService.diagnose(file, entityType, entityId);
        return ResponseEntity.ok(ApiResponse.success("Disease diagnosis completed", result));
    }

    @PostMapping(value = "/voice/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<VoiceTranscriptionService.TranscriptionResult>> transcribeVoice(
            @RequestPart("audio") MultipartFile audio,
            @RequestParam(defaultValue = "hi") String language
    ) {
        return ResponseEntity.ok(ApiResponse.success("Audio transcribed",
                voiceTranscriptionService.transcribe(audio, language)));
    }

    @PostMapping("/voice/synthesize")
    public ResponseEntity<ApiResponse<VoiceSynthesisService.SynthesisResult>> synthesizeVoice(
            @RequestBody Map<String, String> payload
    ) {
        String text = payload.getOrDefault("text", "");
        String language = payload.getOrDefault("language", "hi");
        return ResponseEntity.ok(ApiResponse.success("Speech synthesis payload ready",
                voiceSynthesisService.prepareForPlayback(text, language)));
    }

    private void sendEvent(SseEmitter emitter, String eventName, Object data) throws IOException {
        emitter.send(SseEmitter.event().name(eventName).data(data));
    }

    private void persistConversation(
            UUID userId,
            ChatQueryDto query,
            AiSpecialist.SpecialistResponse response,
            boolean verified,
            List<String> warnings
    ) {
        if (userId == null) {
            return;
        }
        try {
            AiConversationHistory history = query.getConversationId() != null
                    ? conversationRepository.findByIdAndUserId(query.getConversationId(), userId)
                            .orElseGet(() -> createHistory(userId, query, response.getProtocol()))
                    : createHistory(userId, query, response.getProtocol());

            AiConversationHistory savedHistory = conversationRepository.save(history);

            messageRepository.save(AiMessage.builder()
                    .conversationId(savedHistory.getId())
                    .role("USER")
                    .content(query.getQuery())
                    .build());

            String citationStr = response.getCitations() != null && !response.getCitations().isEmpty()
                    ? response.getCitations().get(0).getCitationLabel()
                    : response.getProtocol();

            messageRepository.save(AiMessage.builder()
                    .conversationId(savedHistory.getId())
                    .role("ASSISTANT")
                    .content(response.getAnswer())
                    .agentName(response.getAgentName())
                    .protocolCitation(citationStr)
                    .verified(verified)
                    .verificationWarnings(warnings != null && !warnings.isEmpty() ? String.join("; ", warnings) : null)
                    .build());
        } catch (Exception ex) {
            log.warn("Failed to persist AI conversation history: {}", ex.getMessage());
        }
    }

    private AiConversationHistory createHistory(UUID userId, ChatQueryDto query, String domain) {
        String title = query.getQuery().length() > 80
                ? query.getQuery().substring(0, 80) + "..."
                : query.getQuery();
        return AiConversationHistory.builder()
                .userId(userId)
                .farmId(query.getFarmId())
                .pondId(query.getPondId())
                .shedId(query.getShedId())
                .domain(domain)
                .title(title)
                .language(query.getLanguage() != null ? query.getLanguage() : "en")
                .build();
    }
}
