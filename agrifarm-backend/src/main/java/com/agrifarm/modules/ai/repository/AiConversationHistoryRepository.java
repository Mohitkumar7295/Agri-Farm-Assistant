package com.agrifarm.modules.ai.repository;

import com.agrifarm.modules.ai.model.AiConversationHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AiConversationHistoryRepository extends JpaRepository<AiConversationHistory, UUID> {

    List<AiConversationHistory> findByUserIdOrderByUpdatedAtDesc(UUID userId);

    Optional<AiConversationHistory> findByIdAndUserId(UUID id, UUID userId);
}
