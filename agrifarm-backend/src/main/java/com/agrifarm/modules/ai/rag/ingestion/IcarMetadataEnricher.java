package com.agrifarm.modules.ai.rag.ingestion;

import org.springframework.ai.document.Document;
import org.springframework.ai.document.DocumentTransformer;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Enriches Spring AI Document chunks extracted from ICAR-CIFA / ICAR-CARI PDFs and CSVs
 * with standardized { domain, species, stage, source } metadata for filtered pgvector retrieval.
 */
@Component
public class IcarMetadataEnricher implements DocumentTransformer {

    public static final String META_DOMAIN = "domain";
    public static final String META_SPECIES = "species";
    public static final String META_STAGE = "stage";
    public static final String META_SOURCE = "source";

    private static final List<String> FISHERIES_SPECIES = List.of(
            "Rohu", "Catla", "Mrigal", "Pangasius", "Tilapia", "Common Carp",
            "Grass Carp", "Silver Carp", "Prawn", "Shrimp", "Magur", "Singhi"
    );

    private static final List<String> POULTRY_SPECIES = List.of(
            "Broiler", "Layer", "Desi", "Kadaknath", "Quail", "Duck", "Turkey"
    );

    @Override
    public List<Document> apply(List<Document> documents) {
        return enrich(documents, null);
    }

    /**
     * Enriches document chunks with { domain, species, stage, source } metadata.
     *
     * @param documents      raw or split Spring AI documents
     * @param domainOverride optional explicit domain (FISHERIES, POULTRY, THRESHOLDS)
     * @return enriched documents
     */
    public List<Document> enrich(List<Document> documents, String domainOverride) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }

        List<Document> enriched = new ArrayList<>(documents.size());
        for (Document doc : documents) {
            Map<String, Object> metadata = new HashMap<>(doc.getMetadata());
            String sourceName = resolveSourceName(metadata);
            String text = doc.getText() != null ? doc.getText() : "";
            String combined = (sourceName + " " + text).toLowerCase(Locale.ROOT);

            String domain = resolveDomain(domainOverride, combined);
            String species = resolveSpecies(domain, combined);
            String stage = resolveStage(domain, combined);

            metadata.putIfAbsent(META_SOURCE, sourceName);
            metadata.put(META_DOMAIN, domain);
            metadata.put(META_SPECIES, species);
            metadata.put(META_STAGE, stage);

            enriched.add(Document.builder()
                    .id(doc.getId())
                    .text(text)
                    .metadata(metadata)
                    .build());
        }
        return enriched;
    }

    private String resolveSourceName(Map<String, Object> metadata) {
        Object fileName = metadata.get("file_name");
        if (fileName != null && StringUtils.hasText(fileName.toString())) {
            return fileName.toString();
        }
        Object source = metadata.get(META_SOURCE);
        if (source != null && StringUtils.hasText(source.toString())) {
            return source.toString();
        }
        return "ICAR-Reference-Document";
    }

    private String resolveDomain(String domainOverride, String combinedLower) {
        if (StringUtils.hasText(domainOverride) && !"ALL".equalsIgnoreCase(domainOverride)) {
            return domainOverride.trim().toUpperCase(Locale.ROOT);
        }
        if (containsAny(combinedLower, "icar-cari", "poultry", "broiler", "layer", "kadaknath", "ranikhet", "marek", "ibd", "shed", "hatchery")) {
            return "POULTRY";
        }
        if (containsAny(combinedLower, "icar-cifa", "fish", "aquaculture", "pond", "rohu", "catla", "mrigal", "pangasius", "tilapia", "polyculture", "aerator")) {
            return "FISHERIES";
        }
        if (containsAny(combinedLower, "threshold", "water quality", "dissolved oxygen", "ammonia", "nitrite", "ph range")) {
            return "THRESHOLDS";
        }
        return "GENERAL";
    }

    private String resolveSpecies(String domain, String combinedLower) {
        if ("POULTRY".equals(domain)) {
            for (String sp : POULTRY_SPECIES) {
                if (combinedLower.contains(sp.toLowerCase(Locale.ROOT))) {
                    return sp.toUpperCase(Locale.ROOT);
                }
            }
            return "POULTRY_ALL";
        }
        if ("FISHERIES".equals(domain) || "THRESHOLDS".equals(domain)) {
            for (String sp : FISHERIES_SPECIES) {
                if (combinedLower.contains(sp.toLowerCase(Locale.ROOT))) {
                    return sp.toUpperCase(Locale.ROOT).replace(' ', '_');
                }
            }
            if (combinedLower.contains("indian major carp") || combinedLower.contains("imc")) {
                return "INDIAN_MAJOR_CARP";
            }
            return "FISHERIES_ALL";
        }
        return "ALL";
    }

    private String resolveStage(String domain, String combinedLower) {
        if (containsAny(combinedLower, "vaccine", "vaccination", "ranikhet", "marek", "ibd", "fowl pox", "lasota")) {
            return "VACCINATION";
        }
        if (containsAny(combinedLower, "disease", "lesion", "ulcer", "mortality", "treatment", "withdrawal", "antibiotic", "cifax", "kmno4")) {
            return "DISEASE_MANAGEMENT";
        }
        if (containsAny(combinedLower, "water quality", "dissolved oxygen", "ammonia", "nitrite", "alkalinity", "aeration", "hypoxia")) {
            return "WATER_QUALITY";
        }
        if ("POULTRY".equals(domain)) {
            if (containsAny(combinedLower, "brood", "chick", "day-old", "doc")) {
                return "BROODING";
            }
            if (containsAny(combinedLower, "starter")) {
                return "STARTER";
            }
            if (containsAny(combinedLower, "finisher")) {
                return "FINISHER";
            }
            if (containsAny(combinedLower, "lay", "egg")) {
                return "LAYING";
            }
            return "GROWER";
        }
        if ("FISHERIES".equals(domain)) {
            if (containsAny(combinedLower, "spawn", "hatchery", "fry")) {
                return "NURSERY";
            }
            if (containsAny(combinedLower, "fingerling", "stocking")) {
                return "FINGERLING";
            }
            if (containsAny(combinedLower, "harvest", "marketable")) {
                return "HARVEST";
            }
            return "GROW_OUT";
        }
        return "GENERAL";
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }
}
