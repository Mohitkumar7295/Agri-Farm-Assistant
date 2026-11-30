package com.agrifarm.modules.ai.verification;

import com.agrifarm.modules.ai.dto.ChatQueryDto;
import lombok.Builder;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Hard scientific threshold matrix derived from ICAR-CIFA & ICAR-CARI standards
 * (docs/SCIENTIFIC_THRESHOLDS.md). Used by Stage2VerificationLayer to override
 * or flag unsafe AI recommendations.
 */
@Component
public class ScientificThresholdMatrix {

    // Fisheries Water Quality Limits (ICAR-CIFA)
    public static final double DO_LETHAL_MIN = 1.0;
    public static final double DO_CRITICAL_MAX = 2.9;
    public static final double DO_OPTIMAL_MIN = 5.0;
    public static final double DO_OPTIMAL_MAX = 8.5;
    public static final double DO_WARNING_HIGH = 12.0;

    public static final double PH_LETHAL_MIN = 4.5;
    public static final double PH_OPTIMAL_MIN = 6.8;
    public static final double PH_OPTIMAL_MAX = 8.2;
    public static final double PH_WARNING_HIGH = 8.5;
    public static final double PH_LETHAL_MAX = 10.5;

    public static final double NH3_OPTIMAL_MAX = 0.02;
    public static final double NH3_CRITICAL_MIN = 0.05;
    public static final double NH3_LETHAL_MAX = 0.20;

    public static final double NO2_OPTIMAL_MAX = 0.05;
    public static final double NO2_CRITICAL_MIN = 0.20;
    public static final double NO2_LETHAL_MAX = 1.00;

    public static final double TEMP_LETHAL_MIN = 12.0;
    public static final double TEMP_OPTIMAL_MIN = 26.0;
    public static final double TEMP_OPTIMAL_MAX = 32.0;
    public static final double TEMP_WARNING_HIGH = 33.0;
    public static final double TEMP_LETHAL_MAX = 38.0;

    public static final double TRANSPARENCY_LETHAL_MIN = 15.0;
    public static final double TRANSPARENCY_OPTIMAL_MIN = 30.0;
    public static final double TRANSPARENCY_OPTIMAL_MAX = 45.0;
    public static final double TRANSPARENCY_WARNING_HIGH = 50.0;
    public static final double TRANSPARENCY_LETHAL_MAX = 75.0;

    // Poultry THI Limits (ICAR-CARI)
    public static final double THI_COMFORT_MAX = 70.0;
    public static final double THI_ALERT_MAX = 75.0;
    public static final double THI_DANGER_MAX = 81.0;
    public static final double THI_EMERGENCY_MIN = 82.0;

    // Safe Chemical Dosage Upper Bounds
    public static final double MAX_KMNO4_PPM = 5.0;
    public static final double MAX_LIME_KG_PER_HA = 400.0;
    public static final double MAX_ROCK_SALT_KG_PER_ACRE = 100.0;
    public static final double MAX_CIFAX_L_PER_HA_M = 1.0;

    // DAHD / ICAR-CARI Mandatory Withdrawal Periods (days)
    public static final Map<String, Integer> VACCINE_WITHDRAWAL_DAYS = Map.of(
            "MAREK", 0,
            "RANIKHET", 0,
            "IBD", 0,
            "FOWL_POX", 21,
            "EDS_76", 28
    );

    /**
     * Computes Poultry Temperature-Humidity Index:
     * THI = 0.8 * T + (RH / 100.0) * (T - 14.4) + 46.4
     */
    public double calculatePoultryThi(double ambientTempC, double relativeHumidityPercent) {
        return 0.8 * ambientTempC + (relativeHumidityPercent / 100.0) * (ambientTempC - 14.4) + 46.4;
    }

    /**
     * Evaluates all telemetry fields present on ChatQueryDto against ICAR hard limits.
     */
    public List<ThresholdBreach> evaluateTelemetry(ChatQueryDto query) {
        List<ThresholdBreach> breaches = new ArrayList<>();
        if (query == null) {
            return breaches;
        }

        if (query.getDissolvedOxygen() != null) {
            double doVal = query.getDissolvedOxygen();
            if (doVal < DO_LETHAL_MIN) {
                breaches.add(ThresholdBreach.critical("Dissolved Oxygen (DO)", doVal + " mg/L",
                        "LETHAL HYPOXIA: Turn on mechanical aerators immediately, suspend all feeding, and pump fresh water."));
            } else if (doVal <= DO_CRITICAL_MAX) {
                breaches.add(ThresholdBreach.critical("Dissolved Oxygen (DO)", doVal + " mg/L",
                        "CRITICAL DO STRESS: Activate aerators immediately and suspend feeding until DO >= 5.0 mg/L."));
            } else if (doVal > DO_WARNING_HIGH) {
                breaches.add(ThresholdBreach.warning("Dissolved Oxygen (DO)", doVal + " mg/L",
                        "SUPERSATURATION RISK: Monitor for gas bubble disease; reduce daytime aeration."));
            }
        }

        if (query.getPh() != null) {
            double ph = query.getPh();
            if (ph < PH_LETHAL_MIN || ph > PH_LETHAL_MAX) {
                breaches.add(ThresholdBreach.critical("Water pH", String.valueOf(ph),
                        ph < PH_LETHAL_MIN
                                ? "LETHAL ACIDIC WATER: Apply agricultural lime (CaCO3) at 200-400 kg/ha."
                                : "LETHAL ALKALINE WATER: Apply gypsum or alum and perform partial water exchange."));
            } else if (ph < PH_OPTIMAL_MIN || ph >= PH_WARNING_HIGH) {
                breaches.add(ThresholdBreach.warning("Water pH", String.valueOf(ph),
                        ph < PH_OPTIMAL_MIN
                                ? "Acidic pH stress: Apply agricultural lime (CaCO3) at 200-400 kg/ha."
                                : "Alkaline pH warning: Apply gypsum/alum and halt liming."));
            }
        }

        if (query.getAmmoniaMgL() != null) {
            double nh3 = query.getAmmoniaMgL();
            if (nh3 > NH3_LETHAL_MAX) {
                breaches.add(ThresholdBreach.critical("Un-ionized Ammonia (NH3)", nh3 + " mg/L",
                        "LETHAL AMMONIA: Immediate 20-30% water exchange, stop feeding, reduce protein, add zeolite/probiotics."));
            } else if (nh3 > NH3_CRITICAL_MIN) {
                breaches.add(ThresholdBreach.critical("Un-ionized Ammonia (NH3)", nh3 + " mg/L",
                        "CRITICAL AMMONIA STRESS: Perform 20-30% water exchange, reduce feed protein, apply zeolite/probiotics."));
            }
        }

        if (query.getNitriteMgL() != null) {
            double no2 = query.getNitriteMgL();
            if (no2 > NO2_LETHAL_MAX) {
                breaches.add(ThresholdBreach.critical("Nitrite (NO2-)", no2 + " mg/L",
                        "LETHAL NITRITE (Brown Blood Risk): Broadcast non-iodized raw rock salt (NaCl) at 50-100 kg/acre immediately."));
            } else if (no2 > NO2_CRITICAL_MIN) {
                breaches.add(ThresholdBreach.critical("Nitrite (NO2-)", no2 + " mg/L",
                        "CRITICAL NITRITE: Broadcast non-iodized raw rock salt (NaCl) at 50-100 kg/acre and aerate."));
            }
        }

        if (query.getWaterTempC() != null) {
            double temp = query.getWaterTempC();
            if (temp < TEMP_LETHAL_MIN || temp > TEMP_LETHAL_MAX) {
                breaches.add(ThresholdBreach.critical("Water Temperature", temp + " °C",
                        temp > TEMP_LETHAL_MAX
                                ? "LETHAL HEAT: Increase pond depth >= 5 ft, run fountain aerators at night, suspend heavy feeding."
                                : "LETHAL COLD: Halt feeding and maintain >= 5 ft pond depth."));
            } else if (temp >= TEMP_WARNING_HIGH) {
                breaches.add(ThresholdBreach.warning("Water Temperature", temp + " °C",
                        "HEAT STRESS: Increase pond depth >= 5 ft and run night aerators."));
            }
        }

        if (query.getTransparencyCm() != null) {
            double secchi = query.getTransparencyCm();
            if (secchi < TRANSPARENCY_LETHAL_MIN) {
                breaches.add(ThresholdBreach.critical("Secchi Transparency", secchi + " cm",
                        "ALGAL BLOOM RISK (< 15 cm): Halt all manure/fertilizer; monitor overnight DO closely."));
            } else if (secchi > TRANSPARENCY_LETHAL_MAX) {
                breaches.add(ThresholdBreach.warning("Secchi Transparency", secchi + " cm",
                        "NUTRIENT POOR WATER (> 75 cm): Fertilize pond with cow dung + SSP per ICAR-CIFA schedule."));
            }
        }

        if (query.getAmbientTempC() != null && query.getRelativeHumidity() != null) {
            double thi = calculatePoultryThi(query.getAmbientTempC(), query.getRelativeHumidity());
            String formattedThi = String.format("%.1f", thi);
            if (thi >= THI_EMERGENCY_MIN) {
                breaches.add(ThresholdBreach.critical("Poultry THI", formattedThi,
                        "EMERGENCY HEAT STRESS (THI >= 82): Withdraw feed during hottest hours (11:00 AM - 04:00 PM), run roof sprinklers/foggers, add Vitamin C + electrolytes."));
            } else if (thi > THI_ALERT_MAX) {
                breaches.add(ThresholdBreach.warning("Poultry THI", formattedThi,
                        "DANGER HEAT STRESS (THI 76-81): Activate roof sprinklers/foggers and supplement drinking water with Vitamin C & electrolytes (KCl, NaHCO3)."));
            }
        }

        return breaches;
    }

    @Data
    @Builder
    public static class ThresholdBreach {
        private String severity;
        private String parameter;
        private String observedValue;
        private String mandatoryAction;

        public static ThresholdBreach critical(String parameter, String observedValue, String mandatoryAction) {
            return ThresholdBreach.builder()
                    .severity("CRITICAL")
                    .parameter(parameter)
                    .observedValue(observedValue)
                    .mandatoryAction(mandatoryAction)
                    .build();
        }

        public static ThresholdBreach warning(String parameter, String observedValue, String mandatoryAction) {
            return ThresholdBreach.builder()
                    .severity("WARNING")
                    .parameter(parameter)
                    .observedValue(observedValue)
                    .mandatoryAction(mandatoryAction)
                    .build();
        }
    }
}
