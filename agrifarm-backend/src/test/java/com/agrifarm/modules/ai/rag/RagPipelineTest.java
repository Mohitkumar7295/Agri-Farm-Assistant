package com.agrifarm.modules.ai.rag;

import com.agrifarm.modules.ai.rag.ingestion.IcarMetadataEnricher;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagPipelineTest {

    @Test
    void metadataEnricherTagsFisheriesAndPoultryChunks() {
        IcarMetadataEnricher enricher = new IcarMetadataEnricher();

        Document fishDoc = new Document(
                "ICAR-CIFA protocol: Rohu fingerling stocking density and dissolved oxygen management.",
                Map.of("file_name", "ICAR-CIFA-Carp-Culture.pdf", "page_number", 12)
        );
        Document poultryDoc = new Document(
                "ICAR-CARI guideline: Broiler Ranikhet vaccination schedule using LaSota strain at day 7.",
                Map.of("file_name", "ICAR-CARI-Poultry-Manual.pdf", "page_number", 5)
        );

        List<Document> enriched = enricher.apply(List.of(fishDoc, poultryDoc));

        assertEquals(2, enriched.size());
        assertEquals("FISHERIES", enriched.get(0).getMetadata().get(IcarMetadataEnricher.META_DOMAIN));
        assertEquals("ROHU", enriched.get(0).getMetadata().get(IcarMetadataEnricher.META_SPECIES));
        assertEquals("WATER_QUALITY", enriched.get(0).getMetadata().get(IcarMetadataEnricher.META_STAGE));
        assertEquals("ICAR-CIFA-Carp-Culture.pdf", enriched.get(0).getMetadata().get(IcarMetadataEnricher.META_SOURCE));

        assertEquals("POULTRY", enriched.get(1).getMetadata().get(IcarMetadataEnricher.META_DOMAIN));
        assertEquals("BROILER", enriched.get(1).getMetadata().get(IcarMetadataEnricher.META_SPECIES));
        assertEquals("VACCINATION", enriched.get(1).getMetadata().get(IcarMetadataEnricher.META_STAGE));
    }

    @Test
    @SuppressWarnings("unchecked")
    void retrieverMergesSemanticAndKeywordResultsWithCitations() {
        VectorStore vectorStore = mock(VectorStore.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);

        Document semanticDoc = Document.builder()
                .id("doc-1")
                .text("Maintain dissolved oxygen above 5.0 mg/L for Rohu grow-out ponds.")
                .metadata(Map.of(
                        "source", "ICAR-CIFA-Water.pdf",
                        "domain", "FISHERIES",
                        "species", "ROHU",
                        "stage", "WATER_QUALITY",
                        "page_number", 8
                ))
                .score(0.91)
                .build();

        Document keywordDoc = Document.builder()
                .id("doc-2")
                .text("Use KMnO4 dip at 5 ppm for ectoparasite control in Rohu.")
                .metadata(Map.of(
                        "source", "ICAR-CIFA-Health.pdf",
                        "domain", "FISHERIES",
                        "species", "ROHU",
                        "stage", "DISEASE_MANAGEMENT",
                        "page_number", 14
                ))
                .score(0.85)
                .build();

        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(semanticDoc));
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(keywordDoc));

        PgVectorKnowledgeRetriever retriever = new PgVectorKnowledgeRetriever(vectorStore, jdbcTemplate);
        List<PgVectorKnowledgeRetriever.CitedKnowledge> results =
                retriever.retrieveWithCitations("Rohu low dissolved oxygen", "FISHERIES", "ROHU", 5);

        assertEquals(2, results.size());
        assertTrue(results.get(0).getCitationLabel().contains("ICAR-CIFA-Water.pdf"));
    }

    @Test
    void promptTemplateManagerMergesContextProtocolsAndQuery() {
        PromptTemplateManager manager = new PromptTemplateManager();
        PgVectorKnowledgeRetriever.CitedKnowledge citation = PgVectorKnowledgeRetriever.CitedKnowledge.builder()
                .content("Operate paddle-wheel aerators between 02:00 AM and 06:00 AM when DO < 4.0 mg/L.")
                .citationLabel("[ICAR-CIFA.pdf | p.10 | FISHERIES/WATER_QUALITY]")
                .build();

        Prompt prompt = manager.buildAdvisoryPrompt(
                "Pond 2: Rohu + Catla, DO = 3.6 mg/L, Temp = 29C",
                List.of(citation),
                "What should I do tonight for low DO?",
                "en"
        );

        String fullPrompt = prompt.getContents();
        assertTrue(fullPrompt.contains("Pond 2: Rohu + Catla"));
        assertTrue(fullPrompt.contains("[ICAR-CIFA.pdf | p.10 | FISHERIES/WATER_QUALITY]"));
        assertTrue(fullPrompt.contains("What should I do tonight for low DO?"));
    }
}
