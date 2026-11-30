package com.agrifarm.modules.ai.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "ai_messages")
public class AiMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "conversation_id", nullable = false)
    private UUID conversationId;

    @Column(nullable = false, length = 30)
    private String role;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "agent_name", length = 100)
    private String agentName;

    @Column(name = "protocol_citation", length = 500)
    private String protocolCitation;

    @Column(nullable = false)
    @Builder.Default
    private boolean verified = true;

    @Column(name = "verification_warnings", columnDefinition = "TEXT")
    private String verificationWarnings;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
