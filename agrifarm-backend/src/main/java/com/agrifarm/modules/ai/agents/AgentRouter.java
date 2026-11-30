package com.agrifarm.modules.ai.agents;

import com.agrifarm.modules.ai.dto.ChatQueryDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;

/**
 * Routes incoming farmer queries by intent, entity context (pondId/shedId), and species
 * to the appropriate ICAR domain specialist.
 */
@Service
@RequiredArgsConstructor
public class AgentRouter {

    private static final List<String> FISHERIES_KEYWORDS = List.of(
            "fish", "pond", "rohu", "catla", "mrigal", "pangasius", "tilapia", "carp",
            "prawn", "shrimp", "aerator", "hypoxia", "dissolved oxygen", "alkalinity",
            "secchi", "gill", "ulcer", "eus", "cifax", "polyculture", "मछली", "तालाब", "रोहू", "गलफड़"
    );

    private static final List<String> POULTRY_KEYWORDS = List.of(
            "poultry", "chicken", "broiler", "layer", "desi", "kadaknath", "quail",
            "shed", "hatchery", "chick", "egg", "ranikhet", "marek", "ibd", "fowl pox",
            "vaccine", "thi", "heat stress", "litter", "मुर्गी", "ब्रॉयलर", "अंडा", "टीका"
    );

    private static final List<String> MANAGEMENT_KEYWORDS = List.of(
            "cost", "profit", "expense", "loan", "subsidy", "harvest", "market",
            "budget", "cop", "roi", "schedule", "inventory", "खर्च", "लाभ", "बाजार"
    );

    private final FisheriesAiSpecialist fisheriesAiSpecialist;
    private final PoultryAiSpecialist poultryAiSpecialist;
    private final FarmManagementAiSpecialist farmManagementAiSpecialist;

    /**
     * Resolves the target specialist for the given query without executing it.
     */
    public AiSpecialist resolveSpecialist(ChatQueryDto query) {
        if (query == null) {
            return farmManagementAiSpecialist;
        }

        if (query.getPondId() != null && query.getShedId() == null) {
            return fisheriesAiSpecialist;
        }
        if (query.getShedId() != null && query.getPondId() == null) {
            return poultryAiSpecialist;
        }

        if (StringUtils.hasText(query.getDomain())) {
            String d = query.getDomain().trim().toLowerCase(Locale.ROOT);
            if ("fisheries".equals(d)) {
                return fisheriesAiSpecialist;
            }
            if ("poultry".equals(d)) {
                return poultryAiSpecialist;
            }
            if ("management".equals(d) || "farm".equals(d)) {
                return farmManagementAiSpecialist;
            }
        }

        String text = ((query.getQuery() != null ? query.getQuery() : "") + " "
                + (StringUtils.hasText(query.getSpecies()) ? query.getSpecies() : ""))
                .toLowerCase(Locale.ROOT);

        int fishScore = scoreMatches(text, FISHERIES_KEYWORDS);
        int poultryScore = scoreMatches(text, POULTRY_KEYWORDS);
        int mgmtScore = scoreMatches(text, MANAGEMENT_KEYWORDS);

        if (mgmtScore > fishScore && mgmtScore > poultryScore) {
            return farmManagementAiSpecialist;
        }
        if (fishScore > poultryScore) {
            return fisheriesAiSpecialist;
        }
        if (poultryScore > fishScore) {
            return poultryAiSpecialist;
        }
        if (query.getDissolvedOxygen() != null || query.getWaterTempC() != null || query.getNitriteMgL() != null) {
            return fisheriesAiSpecialist;
        }
        if (query.getAmbientTempC() != null && query.getRelativeHumidity() != null) {
            return poultryAiSpecialist;
        }
        return farmManagementAiSpecialist;
    }

    /**
     * Routes and executes the query via the selected specialist.
     */
    public AiSpecialist.SpecialistResponse routeAndAdvise(ChatQueryDto query) {
        return resolveSpecialist(query).advise(query);
    }

    private int scoreMatches(String text, List<String> keywords) {
        int score = 0;
        for (String kw : keywords) {
            if (text.contains(kw)) {
                score++;
            }
        }
        return score;
    }
}
