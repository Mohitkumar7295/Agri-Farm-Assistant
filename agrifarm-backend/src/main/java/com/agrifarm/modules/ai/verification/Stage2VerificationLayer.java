package com.agrifarm.modules.ai.verification;

import com.agrifarm.modules.ai.dto.ChatQueryDto;
import com.agrifarm.modules.ai.dto.DiagnosisResultDto;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage-2 Verification Layer that validates all AI advisory and clinical/dosage responses
 * against ScientificThresholdMatrix before reaching the client.
 */
@Component
@RequiredArgsConstructor
public class Stage2VerificationLayer {

    private static final Pattern KMNO4_PPM_PATTERN =
            Pattern.compile("(?:kmno4|potassium\\s+permanganate)[^.\\n]{0,40}?(\\d+(?:\\.\\d+)?)\\s*ppm",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern LIME_KG_HA_PATTERN =
            Pattern.compile("(?:lime|caco3)[^.\\n]{0,40}?(\\d+(?:\\.\\d+)?)\\s*kg/ha",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern ANTIBIOTIC_PATTERN =
            Pattern.compile("\\b(oxytetracycline|enrofloxacin|ciprofloxacin|chloramphenicol|tetracycline)\\b",
                    Pattern.CASE_INSENSITIVE);

    private final ScientificThresholdMatrix thresholdMatrix;

    /**
     * Validates an AI advisory response against live telemetry breaches and chemical safety bounds.
     */
    public VerificationResult verifyAdvisory(String rawResponse, ChatQueryDto query) {
        List<String> warnings = new ArrayList<>();
        List<String> overrides = new ArrayList<>();
        String sanitized = rawResponse != null ? rawResponse.trim() : "";
        boolean verified = true;

        // 1. Evaluate live telemetry breaches and enforce mandatory ICAR overrides
        List<ScientificThresholdMatrix.ThresholdBreach> breaches = thresholdMatrix.evaluateTelemetry(query);
        StringBuilder overrideHeader = new StringBuilder();
        for (ScientificThresholdMatrix.ThresholdBreach breach : breaches) {
            if ("CRITICAL".equals(breach.getSeverity())) {
                String msg = String.format("[%s - %s: %s] %s",
                        breach.getSeverity(), breach.getParameter(), breach.getObservedValue(), breach.getMandatoryAction());
                overrides.add(msg);
                overrideHeader.append("⚠️ ").append(msg).append("\n");
            } else {
                warnings.add(String.format("[%s - %s: %s] %s",
                        breach.getSeverity(), breach.getParameter(), breach.getObservedValue(), breach.getMandatoryAction()));
            }
        }

        // Block dangerous feeding advice during critical DO/ammonia/THI emergencies
        if (!overrides.isEmpty() && sanitized.toLowerCase(Locale.ROOT).contains("increase feed")) {
            verified = false;
            warnings.add("Unsafe feeding recommendation blocked due to critical environmental stress.");
            sanitized = sanitized.replaceAll("(?i)increase\\s+feed(?:ing)?", "SUSPEND feeding immediately");
        }

        // 2. Check chemical dosage upper bounds
        Matcher kmno4Matcher = KMNO4_PPM_PATTERN.matcher(sanitized);
        while (kmno4Matcher.find()) {
            double ppm = Double.parseDouble(kmno4Matcher.group(1));
            if (ppm > ScientificThresholdMatrix.MAX_KMNO4_PPM) {
                verified = false;
                warnings.add(String.format(
                        "KMnO4 dosage %.1f ppm exceeds ICAR-CIFA safe limit (<= %.1f ppm). Consult a fisheries officer.",
                        ppm, ScientificThresholdMatrix.MAX_KMNO4_PPM));
            }
        }

        Matcher limeMatcher = LIME_KG_HA_PATTERN.matcher(sanitized);
        while (limeMatcher.find()) {
            double kgHa = Double.parseDouble(limeMatcher.group(1));
            if (kgHa > ScientificThresholdMatrix.MAX_LIME_KG_PER_HA) {
                verified = false;
                warnings.add(String.format(
                        "Agricultural lime dosage %.0f kg/ha exceeds standard ICAR-CIFA bound (200-400 kg/ha).",
                        kgHa));
            }
        }

        // 3. Enforce antibiotic withdrawal period notice
        if (ANTIBIOTIC_PATTERN.matcher(sanitized).find()
                && !sanitized.toLowerCase(Locale.ROOT).contains("withdrawal")) {
            warnings.add("Antibiotic mentioned without withdrawal period: enforce mandatory pre-harvest withdrawal period per ICAR/FSSAI.");
        }

        if (!overrideHeader.isEmpty()) {
            sanitized = overrideHeader + "\n" + sanitized;
        }

        return VerificationResult.builder()
                .verified(verified)
                .sanitizedResponse(sanitized)
                .warnings(warnings)
                .triggeredOverrides(overrides)
                .build();
    }

    /**
     * Validates a structured disease diagnosis result against ICAR verification rules.
     */
    public DiagnosisResultDto verifyDiagnosis(DiagnosisResultDto diagnosis) {
        if (diagnosis == null) {
            return null;
        }
        if (diagnosis.getObservedSymptoms() == null) {
            diagnosis.setObservedSymptoms(new ArrayList<>());
        }
        if (diagnosis.getPrecautions() == null) {
            diagnosis.setPrecautions(new ArrayList<>());
        }
        if (diagnosis.getTreatmentSteps() == null) {
            diagnosis.setTreatmentSteps(new ArrayList<>());
        }
        if (diagnosis.getRagCitations() == null) {
            diagnosis.setRagCitations(new ArrayList<>());
        }
        if (!StringUtils.hasText(diagnosis.getVerifiedRemedy()) && !diagnosis.getTreatmentSteps().isEmpty()) {
            diagnosis.setVerifiedRemedy(String.join(" ", diagnosis.getTreatmentSteps()));
        }

        List<String> warnings = diagnosis.getVerificationWarnings() != null
                ? new ArrayList<>(diagnosis.getVerificationWarnings())
                : new ArrayList<>();
        boolean verified = true;

        if (!StringUtils.hasText(diagnosis.getIcarProtocolCitation())) {
            verified = false;
            warnings.add("Missing ICAR protocol citation; verify with local veterinary/fisheries officer.");
            diagnosis.setIcarProtocolCitation("Unverified - Pending ICAR Protocol Match");
        }
        if (diagnosis.getDrugWithdrawalPeriodDays() < 0) {
            verified = false;
            diagnosis.setDrugWithdrawalPeriodDays(0);
            warnings.add("Invalid negative withdrawal period reset to 0.");
        }
        String combinedTreatmentText = (diagnosis.getVerifiedRemedy() != null ? diagnosis.getVerifiedRemedy() : "")
                + " " + String.join(" ", diagnosis.getTreatmentSteps());
        if (ANTIBIOTIC_PATTERN.matcher(combinedTreatmentText).find()
                && diagnosis.getDrugWithdrawalPeriodDays() == 0) {
            warnings.add("Antibiotic remedy detected with 0-day withdrawal period; verify statutory withdrawal period before harvest.");
        }

        diagnosis.setVerified(verified);
        diagnosis.setVerificationWarnings(warnings);
        return diagnosis;
    }

    @Data
    @Builder
    public static class VerificationResult {
        private boolean verified;
        private String sanitizedResponse;
        private List<String> warnings;
        private List<String> triggeredOverrides;
    }
}
