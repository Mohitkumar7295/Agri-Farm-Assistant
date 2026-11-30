package com.agrifarm.modules.tasks.controller;

import com.agrifarm.common.response.ApiResponse;
import com.agrifarm.config.TenantContextHolder;
import com.agrifarm.modules.tasks.model.DailyTask;
import com.agrifarm.modules.tasks.repository.DailyTaskRepository;
import com.agrifarm.modules.tasks.service.AiDailyTaskGeneratorService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/tasks")
@RequiredArgsConstructor
public class TaskAlertController {

    private final AiDailyTaskGeneratorService aiTaskGeneratorService;
    private final DailyTaskRepository dailyTaskRepository;

    @PostMapping("/ai-generate")
    public ResponseEntity<ApiResponse<List<AiDailyTaskGeneratorService.GeneratedTaskDto>>> generateAiTasks(
            @RequestBody AiDailyTaskGeneratorService.TaskGenerateRequest request
    ) {
        UUID userId = TenantContextHolder.getTenantId();
        List<AiDailyTaskGeneratorService.GeneratedTaskDto> tasks = aiTaskGeneratorService.generateDailyTasks(request, userId);
        return ResponseEntity.ok(ApiResponse.success("AI daily tasks generated successfully", tasks));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<DailyTask>>> listTasks() {
        UUID userId = TenantContextHolder.getTenantId();
        List<DailyTask> tasks = userId != null
                ? dailyTaskRepository.findAllByUserIdOrderByDueDateDescCreatedAtDesc(userId)
                : List.of();
        return ResponseEntity.ok(ApiResponse.success("Daily tasks retrieved", tasks));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<DailyTask>> createTask(@RequestBody Map<String, Object> body) {
        UUID userId = TenantContextHolder.getTenantId();
        if (userId == null) {
            throw new SecurityException("Authentication required");
        }
        DailyTask task = DailyTask.builder()
                .userId(userId)
                .title(String.valueOf(body.getOrDefault("title", "Farm Task")))
                .description(body.get("description") != null ? String.valueOf(body.get("description")) : null)
                .domain(String.valueOf(body.getOrDefault("domain", "GENERAL")).toUpperCase())
                .priority(String.valueOf(body.getOrDefault("priority", "MEDIUM")).toUpperCase())
                .dueDate(LocalDate.now())
                .completed(false)
                .build();
        return ResponseEntity.ok(ApiResponse.success("Task created", dailyTaskRepository.save(task)));
    }

    @PatchMapping("/{taskId}/toggle")
    public ResponseEntity<ApiResponse<DailyTask>> toggleTask(@PathVariable UUID taskId) {
        UUID userId = TenantContextHolder.getTenantId();
        if (userId == null) {
            throw new SecurityException("Authentication required");
        }
        DailyTask task = dailyTaskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + taskId));
        boolean next = !Boolean.TRUE.equals(task.getCompleted());
        task.setCompleted(next);
        task.setCompletedAt(next ? Instant.now() : null);
        return ResponseEntity.ok(ApiResponse.success("Task updated", dailyTaskRepository.save(task)));
    }

    @DeleteMapping("/{taskId}")
    public ResponseEntity<ApiResponse<Void>> deleteTask(@PathVariable UUID taskId) {
        UUID userId = TenantContextHolder.getTenantId();
        if (userId == null) {
            throw new SecurityException("Authentication required");
        }
        DailyTask task = dailyTaskRepository.findByIdAndUserId(taskId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Task not found: " + taskId));
        dailyTaskRepository.delete(task);
        return ResponseEntity.ok(ApiResponse.success("Task deleted", null));
    }
}
