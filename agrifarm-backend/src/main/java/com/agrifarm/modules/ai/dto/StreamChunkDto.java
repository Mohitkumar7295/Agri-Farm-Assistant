package com.agrifarm.modules.ai.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * SSE stream event payload for /api/v1/ai/advisory/stream.
 * Contract: docs/API_SPECIFICATION.md §10.1
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class StreamChunkDto {

    private String event;
    private String agent;
    private String protocol;
    private String token;
    private String source;
    private Boolean verified;
    private String status;
    private List<String> warnings;

    public static StreamChunkDto agentRouting(String agent, String protocol) {
        return StreamChunkDto.builder()
                .event("agent_routing")
                .agent(agent)
                .protocol(protocol)
                .build();
    }

    public static StreamChunkDto chunk(String token) {
        return StreamChunkDto.builder()
                .event("chunk")
                .token(token)
                .build();
    }

    public static StreamChunkDto citation(String source, boolean verified) {
        return StreamChunkDto.builder()
                .event("citation")
                .source(source)
                .verified(verified)
                .build();
    }

    public static StreamChunkDto verification(boolean verified, List<String> warnings) {
        return StreamChunkDto.builder()
                .event("verification")
                .verified(verified)
                .warnings(warnings)
                .build();
    }

    public static StreamChunkDto done() {
        return StreamChunkDto.builder()
                .event("done")
                .status("COMPLETED")
                .build();
    }
}
