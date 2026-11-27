package com.agrifarm.modules.ai.rag.ingestion;

import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 100% Java Spring AI ETL Pipeline for ICAR-CIFA & ICAR-CARI agricultural PDFs and datasets.
 * Pipeline: PagePdfDocumentReader / TikaDocumentReader -> TokenTextSplitter -> IcarMetadataEnricher -> PgVectorStore.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IcarDocumentIngestionService {

    private static final int EMBEDDING_DIMENSION = 768;
    private static final String VECTOR_STORE_ID = "supabase_pgvector_hnsw";
    private static final int BATCH_SIZE = 100;

    private final VectorStore vectorStore;
    private final IcarMetadataEnricher metadataEnricher;
    private final ResourcePatternResolver resourcePatternResolver;
    private final JdbcTemplate jdbcTemplate;

    @Value("${app.rag.dataset-path:classpath*:datasets/icar/**/*}")
    private String datasetPathPattern;

    @Value("${app.rag.chunk-size:800}")
    private int chunkSize;

    @Value("${app.rag.chunk-overlap:150}")
    private int chunkOverlap;

    @Value("${app.rag.min-chunk-size-chars:200}")
    private int minChunkSizeChars;

    /**
     * Runs the full Spring AI ETL pipeline across configured dataset resources.
     *
     * @param domain       filter domain: ALL, FISHERIES, POULTRY, or THRESHOLDS
     * @param forceReindex if true, clears existing chunks for the target domain before upserting
     * @return ingestion summary matching API_SPECIFICATION.md §13.1
     */
    public IngestResult ingest(String domain, boolean forceReindex) {
        long startMs = System.currentTimeMillis();
        String normalizedDomain = normalizeDomain(domain);

        if (forceReindex) {
            clearExistingVectors(normalizedDomain);
        }

        List<Resource> resources = discoverDatasetResources();
        if (resources.isEmpty()) {
            log.warn("No ICAR dataset resources found for pattern '{}'. Skipping vector upsert.", datasetPathPattern);
            return IngestResult.builder()
                    .documentsProcessed(0)
                    .chunksGenerated(0)
                    .embeddingDimension(EMBEDDING_DIMENSION)
                    .vectorStore(VECTOR_STORE_ID)
                    .durationMs(System.currentTimeMillis() - startMs)
                    .build();
        }

        TokenTextSplitter splitter = createSplitter();

        int documentsProcessed = 0;
        List<Document> allEnrichedChunks = new ArrayList<>();

        for (Resource resource : resources) {
            if (!resource.exists() || !resource.isReadable()) {
                continue;
            }
            String filename = resource.getFilename() != null ? resource.getFilename() : "unknown";
            if (!isSupportedDocument(filename)) {
                continue;
            }

            List<Document> rawDocs = readDocument(resource, filename);
            if (rawDocs.isEmpty()) {
                continue;
            }

            List<Document> splitChunks = splitter.apply(rawDocs);
            String domainOverride = "ALL".equals(normalizedDomain) ? null : normalizedDomain;
            List<Document> enrichedChunks = metadataEnricher.enrich(splitChunks, domainOverride);

            // Filter by requested domain if domain=FISHERIES/POULTRY/THRESHOLDS
            List<Document> filtered = enrichedChunks.stream()
                    .filter(doc -> "ALL".equals(normalizedDomain)
                            || normalizedDomain.equalsIgnoreCase(String.valueOf(doc.getMetadata().get(IcarMetadataEnricher.META_DOMAIN))))
                    .toList();

            if (!filtered.isEmpty()) {
                allEnrichedChunks.addAll(filtered);
                documentsProcessed++;
            }
        }

        upsertInBatches(allEnrichedChunks);

        long durationMs = System.currentTimeMillis() - startMs;
        log.info("ICAR RAG ingestion completed: domain={}, documents={}, chunks={}, durationMs={}",
                normalizedDomain, documentsProcessed, allEnrichedChunks.size(), durationMs);

        return IngestResult.builder()
                .documentsProcessed(documentsProcessed)
                .chunksGenerated(allEnrichedChunks.size())
                .embeddingDimension(EMBEDDING_DIMENSION)
                .vectorStore(VECTOR_STORE_ID)
                .durationMs(durationMs)
                .build();
    }

    /**
     * Ingests an explicit list of Spring Resources (useful for programmatic or test ingestion).
     */
    public IngestResult ingestResources(List<Resource> resources, String domain, boolean forceReindex) {
        long startMs = System.currentTimeMillis();
        String normalizedDomain = normalizeDomain(domain);

        if (forceReindex) {
            clearExistingVectors(normalizedDomain);
        }

        TokenTextSplitter splitter = createSplitter();
        int documentsProcessed = 0;
        List<Document> allChunks = new ArrayList<>();

        for (Resource resource : resources) {
            if (resource == null || !resource.exists()) {
                continue;
            }
            String filename = resource.getFilename() != null ? resource.getFilename() : "document.pdf";
            List<Document> rawDocs = readDocument(resource, filename);
            if (rawDocs.isEmpty()) {
                continue;
            }
            List<Document> chunks = splitter.apply(rawDocs);
            String domainOverride = "ALL".equals(normalizedDomain) ? null : normalizedDomain;
            allChunks.addAll(metadataEnricher.enrich(chunks, domainOverride));
            documentsProcessed++;
        }

        upsertInBatches(allChunks);

        return IngestResult.builder()
                .documentsProcessed(documentsProcessed)
                .chunksGenerated(allChunks.size())
                .embeddingDimension(EMBEDDING_DIMENSION)
                .vectorStore(VECTOR_STORE_ID)
                .durationMs(System.currentTimeMillis() - startMs)
                .build();
    }

    private List<Document> readDocument(Resource resource, String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            try {
                PagePdfDocumentReader pdfReader = new PagePdfDocumentReader(resource);
                List<Document> docs = pdfReader.get();
                if (!docs.isEmpty()) {
                    return docs;
                }
            } catch (Exception ex) {
                log.warn("PagePdfDocumentReader failed for '{}', falling back to TikaDocumentReader: {}",
                        filename, ex.getMessage());
            }
        }
        try {
            TikaDocumentReader tikaReader = new TikaDocumentReader(resource);
            return tikaReader.get();
        } catch (Exception ex) {
            log.error("Failed to extract text from '{}': {}", filename, ex.getMessage());
            return List.of();
        }
    }

    private void upsertInBatches(List<Document> chunks) {
        for (int i = 0; i < chunks.size(); i += BATCH_SIZE) {
            int end = Math.min(i + BATCH_SIZE, chunks.size());
            vectorStore.accept(chunks.subList(i, end));
        }
    }

    private void clearExistingVectors(String normalizedDomain) {
        try {
            if ("ALL".equals(normalizedDomain)) {
                jdbcTemplate.update("DELETE FROM public.vector_store");
                log.info("Cleared all existing vectors from public.vector_store for full reindex.");
            } else {
                int deleted = jdbcTemplate.update(
                        "DELETE FROM public.vector_store WHERE metadata->>'domain' = ?",
                        normalizedDomain
                );
                log.info("Cleared {} existing vectors for domain={} in public.vector_store.", deleted, normalizedDomain);
            }
        } catch (Exception ex) {
            log.warn("Could not clear existing vectors before reindex (table may not exist yet): {}", ex.getMessage());
        }
    }

    private List<Resource> discoverDatasetResources() {
        List<Resource> discovered = new ArrayList<>();
        try {
            Resource[] matched = resourcePatternResolver.getResources(datasetPathPattern);
            for (Resource r : matched) {
                if (r.exists() && r.isReadable() && StringUtils.hasText(r.getFilename())) {
                    discovered.add(r);
                }
            }
        } catch (IOException ex) {
            log.warn("Unable to scan dataset path '{}': {}", datasetPathPattern, ex.getMessage());
        }
        return discovered;
    }

    private boolean isSupportedDocument(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".pdf")
                || lower.endsWith(".csv")
                || lower.endsWith(".txt")
                || lower.endsWith(".md")
                || lower.endsWith(".docx");
    }

    private TokenTextSplitter createSplitter() {
        return new TokenTextSplitter(
                chunkSize,
                minChunkSizeChars,
                5,
                10000,
                true,
                List.of('.', '!', '?', '\n')
        );
    }

    private String normalizeDomain(String domain) {
        if (!StringUtils.hasText(domain)) {
            return "ALL";
        }
        return domain.trim().toUpperCase(Locale.ROOT);
    }

    @Data
    @Builder
    public static class IngestResult {
        private int documentsProcessed;
        private int chunksGenerated;
        private int embeddingDimension;
        private String vectorStore;
        private long durationMs;
    }
}
