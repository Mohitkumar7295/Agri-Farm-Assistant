package com.agrifarm.modules.tasks.repository;

import com.agrifarm.modules.tasks.model.DailyTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DailyTaskRepository extends JpaRepository<DailyTask, UUID> {
    List<DailyTask> findAllByUserIdOrderByDueDateDescCreatedAtDesc(UUID userId);
    List<DailyTask> findAllByUserIdAndDueDateOrderByCreatedAtDesc(UUID userId, LocalDate dueDate);
    Optional<DailyTask> findByIdAndUserId(UUID id, UUID userId);
}
