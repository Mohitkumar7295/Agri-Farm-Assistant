package com.agrifarm.modules.ai.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * Structured disease diagnosis result matching docs/API_SPECIFICATION.md §11.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiagnosisResultDto {

    private String detectedCondition;
    private double confidenceScore;
    private String severity;
    private String verifiedRemedy;
    private int drugWithdrawalPeriodDays;
    private String icarProtocolCitation;

    @Builder.Default
    private boolean verified = true;

    @Builder.Default
    private List<String> verificationWarnings = new ArrayList<>();
}
