package com.agrifarm.modules.ai.rag;

import com.agrifarm.modules.ai.rag.ingestion.IcarMetadataEnricher;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Retrieves ICAR-CIFA / ICAR-CARI agricultural knowledge chunks from Supabase pgvector
 * using metadata-filtered cosine similarity + PostgreSQL full-text hybrid search with citations.
 * Contract: docs/API_SPECIFICATION.md §13.2
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PgVectorKnowledgeRetriever {

    private static final int RRF_K = 60;

    private final VectorStore vectorStore;
    private final JdbcTemplate jdbcTemplate;

    @Value("${app.rag.default-top-k:5}")
    private int defaultTopK;

    @Value("${app.rag.similarity-threshold:0.65}")
    private double similarityThreshold;

    /**
     * Performs hybrid (semantic vector + keyword full-text) retrieval filtered by domain and species.
     *
     * @param query   natural-language user or agent query
     * @param domain  FISHERIES, POULTRY, THRESHOLDS, or ALL/null
     * @param species optional species tag (e.g., ROHU, BROILER) or ALL/null
     * @param topK    maximum number of documents to return
     * @return ranked list of Spring AI Documents with { domain, species, stage, source } metadata
     */
    public List<Document> retrieve(String query, String domain, String species, int topK) {
        if (!StringUtils.hasText(query)) {
            return List.of();
        }
        int limit = topK > 0 ? topK : defaultTopK;

        List<Document> semanticDocs = runSemanticSearch(query, domain, species, limit * 2);
        List<Document> keywordDocs = runKeywordSearch(query, domain, species, limit * 2);

        if (keywordDocs.isEmpty()) {
            return semanticDocs.stream().limit(limit).toList();
        }
        if (semanticDocs.isEmpty()) {
            return keywordDocs.stream().limit(limit).toList();
        }

        return mergeWithReciprocalRankFusion(semanticDocs, keywordDocs, limit);
    }

    /**
     * Convenience method returning structured citations alongside retrieved knowledge chunks.
     */
    public List<CitedKnowledge> retrieveWithCitations(String query, String domain, String species, int topK) {
        return retrieve(query, domain, species, topK).stream()
                .map(doc -> {
                    Map<String, Object> meta = doc.getMetadata();
                    String source = String.valueOf(meta.getOrDefault(IcarMetadataEnricher.META_SOURCE, "ICAR-Reference"));
                    String docDomain = String.valueOf(meta.getOrDefault(IcarMetadataEnricher.META_DOMAIN, "GENERAL"));
                    String docSpecies = String.valueOf(meta.getOrDefault(IcarMetadataEnricher.META_SPECIES, "ALL"));
                    String stage = String.valueOf(meta.getOrDefault(IcarMetadataEnricher.META_STAGE, "GENERAL"));
                    String page = meta.containsKey("page_number") ? String.valueOf(meta.get("page_number")) : "N/A";
                    Double score = doc.getScore();

                    return CitedKnowledge.builder()
                            .id(doc.getId())
                            .content(doc.getText())
                            .source(source)
                            .domain(docDomain)
                            .species(docSpecies)
                            .stage(stage)
                            .pageNumber(page)
                            .score(score)
                            .citationLabel(String.format("[%s | p.%s | %s/%s]", source, page, docDomain, stage))
                            .build();
                })
                .toList();
    }

    private List<Document> runSemanticSearch(String query, String domain, String species, int limit) {
        SearchRequest.Builder builder = SearchRequest.builder()
                .query(query)
                .topK(limit)
                .similarityThreshold(similarityThreshold);

        Filter.Expression filter = buildFilterExpression(domain, species);
        if (filter != null) {
            builder.filterExpression(filter);
        }

        try {
            List<Document> results = vectorStore.similaritySearch(builder.build());
            return results != null ? results : List.of();
        } catch (Exception ex) {
            log.warn("PgVector semantic search failed: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<Document> runKeywordSearch(String query, String domain, String species, int limit) {
        try {
            StringBuilder sql = new StringBuilder(
                    "SELECT id::text, content, metadata::text, " +
                    "ts_rank(to_tsvector('english', content), plainto_tsquery('english', ?)) AS rank " +
                    "FROM public.vector_store " +
                    "WHERE to_tsvector('english', content) @@ plainto_tsquery('english', ?) "
            );
            List<Object> params = new ArrayList<>();
            params.add(query);
            params.add(query);

            if (StringUtils.hasText(domain) && !"ALL".equalsIgnoreCase(domain)) {
                sql.append("AND metadata->>'domain' = ? ");
                params.add(domain.trim().toUpperCase(Locale.ROOT));
            }
            if (StringUtils.hasText(species) && !"ALL".equalsIgnoreCase(species)) {
                sql.append("AND (metadata->>'species' = ? OR metadata->>'species' IN ('FISHERIES_ALL', 'POULTRY_ALL', 'ALL')) ");
                params.add(species.trim().toUpperCase(Locale.ROOT).replace(' ', '_'));
            }

            sql.append("ORDER BY rank DESC LIMIT ?");
            params.add(limit);

            return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
                String id = rs.getString("id");
                String content = rs.getString("content");
                double rank = rs.getDouble("rank");
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("hybrid_fts_rank", rank);
                if (StringUtils.hasText(domain)) {
                    meta.put(IcarMetadataEnricher.META_DOMAIN, domain.trim().toUpperCase(Locale.ROOT));
                }
                if (StringUtils.hasText(species)) {
                    meta.put(IcarMetadataEnricher.META_SPECIES, species.trim().toUpperCase(Locale.ROOT));
                }
                return Document.builder()
                        .id(id)
                        .text(content)
                        .metadata(meta)
                        .score(rank)
                        .build();
            }, params.toArray());
        } catch (Exception ex) {
            log.debug("Hybrid keyword search skipped: {}", ex.getMessage());
            return List.of();
        }
    }

    private Filter.Expression buildFilterExpression(String domain, String species) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        boolean hasDomain = StringUtils.hasText(domain) && !"ALL".equalsIgnoreCase(domain);
        boolean hasSpecies = StringUtils.hasText(species) && !"ALL".equalsIgnoreCase(species);

        if (hasDomain && hasSpecies) {
            return b.and(
                    b.eq(IcarMetadataEnricher.META_DOMAIN, domain.trim().toUpperCase(Locale.ROOT)),
                    b.eq(IcarMetadataEnricher.META_SPECIES, species.trim().toUpperCase(Locale.ROOT).replace(' ', '_'))
            ).build();
        }
        if (hasDomain) {
            return b.eq(IcarMetadataEnricher.META_DOMAIN, domain.trim().toUpperCase(Locale.ROOT)).build();
        }
        if (hasSpecies) {
            return b.eq(IcarMetadataEnricher.META_SPECIES, species.trim().toUpperCase(Locale.ROOT).replace(' ', '_')).build();
        }
        return null;
    }

    private List<Document> mergeWithReciprocalRankFusion(
            List<Document> semanticDocs,
            List<Document> keywordDocs,
            int limit
    ) {
        Map<String, Double> rrfScores = new LinkedHashMap<>();
        Map<String, Document> docByKey = new LinkedHashMap<>();

        for (int i = 0; i < semanticDocs.size(); i++) {
            Document doc = semanticDocs.get(i);
            String key = dedupeKey(doc);
            docByKey.putIfAbsent(key, doc);
            rrfScores.merge(key, 1.0 / (RRF_K + i + 1), Double::sum);
        }

        for (int i = 0; i < keywordDocs.size(); i++) {
            Document doc = keywordDocs.get(i);
            String key = dedupeKey(doc);
            docByKey.putIfAbsent(key, doc);
            rrfScores.merge(key, 1.0 / (RRF_K + i + 1), Double::sum);
        }

        return rrfScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(limit)
                .map(entry -> docByKey.get(entry.getKey()))
                .toList();
    }

    private String dedupeKey(Document doc) {
        if (StringUtils.hasText(doc.getId())) {
            return doc.getId();
        }
        String text = doc.getText() != null ? doc.getText() : "";
        return Integer.toHexString(text.hashCode());
    }

    @Data
    @Builder
    public static class CitedKnowledge {
        private String id;
        private String content;
        private String source;
        private String domain;
        private String species;
        private String stage;
        private String pageNumber;
        private Double score;
        private String citationLabel;
    }
}
