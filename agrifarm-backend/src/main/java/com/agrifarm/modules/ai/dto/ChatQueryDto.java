package com.agrifarm.modules.ai.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatQueryDto {

    @NotBlank(message = "query is required")
    private String query;

    private UUID farmId;
    private UUID pondId;
    private UUID shedId;
    private UUID conversationId;

    private String domain; // fisheries, poultry, management
    private String mode;   // general, batch

    @Builder.Default
    private String language = "en";

    private String species;
    private String farmContextSummary;
    private Map<String, Object> batchContext;

    // Optional live telemetry snapshot for Stage-2 threshold verification
    private Double dissolvedOxygen;
    private Double ph;
    private Double ammoniaMgL;
    private Double nitriteMgL;
    private Double waterTempC;
    private Double transparencyCm;
    private Double ambientTempC;
    private Double relativeHumidity;
}
