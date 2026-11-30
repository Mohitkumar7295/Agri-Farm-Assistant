package com.agrifarm.modules.ai.rag.ingestion;

import com.agrifarm.common.response.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-protected REST trigger for the 100% Java Spring AI ICAR ETL ingestion pipeline.
 * Contract: docs/API_SPECIFICATION.md §13.1
 */
@RestController
@RequestMapping("/api/v1/admin/rag")
@RequiredArgsConstructor
public class RagIngestionController {

    private final IcarDocumentIngestionService ingestionService;

    @PostMapping("/ingest")
    public ResponseEntity<ApiResponse<IcarDocumentIngestionService.IngestResult>> ingest(
            @Valid @RequestBody(required = false) IngestRequest request
    ) {
        String domain = request != null && request.getDomain() != null ? request.getDomain() : "ALL";
        boolean forceReindex = request != null && request.isForceReindex();

        IcarDocumentIngestionService.IngestResult result = ingestionService.ingest(domain, forceReindex);
        return ResponseEntity.ok(ApiResponse.success("ICAR knowledge ingestion completed", result));
    }

    @Data
    public static class IngestRequest {
        @Pattern(
                regexp = "^(ALL|FISHERIES|POULTRY|THRESHOLDS)$",
                message = "domain must be one of ALL, FISHERIES, POULTRY, THRESHOLDS"
        )
        private String domain = "ALL";
        private boolean forceReindex = false;
    }
}
