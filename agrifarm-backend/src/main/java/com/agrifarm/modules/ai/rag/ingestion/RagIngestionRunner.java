package com.agrifarm.modules.ai.rag.ingestion;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * CLI-triggered Spring AI RAG ingestion runner.
 * Usage: java -jar agrifarm-backend.jar --spring.profiles.active=ingest [--domain=ALL] [--forceReindex=false]
 */
@Slf4j
@Component
@Profile("ingest")
@RequiredArgsConstructor
public class RagIngestionRunner implements ApplicationRunner {

    private final IcarDocumentIngestionService ingestionService;

    @Override
    public void run(ApplicationArguments args) {
        String domain = args.containsOption("domain") && !args.getOptionValues("domain").isEmpty()
                ? args.getOptionValues("domain").get(0)
                : "ALL";
        boolean forceReindex = args.containsOption("forceReindex")
                && !args.getOptionValues("forceReindex").isEmpty()
                && Boolean.parseBoolean(args.getOptionValues("forceReindex").get(0));

        log.info("Starting Spring AI ICAR RAG ingestion runner (profile=ingest, domain={}, forceReindex={})",
                domain, forceReindex);

        IcarDocumentIngestionService.IngestResult result = ingestionService.ingest(domain, forceReindex);

        log.info("RAG ingestion runner finished: documentsProcessed={}, chunksGenerated={}, durationMs={}ms",
                result.getDocumentsProcessed(), result.getChunksGenerated(), result.getDurationMs());
    }
}
