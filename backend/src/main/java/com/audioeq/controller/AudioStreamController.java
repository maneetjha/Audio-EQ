package com.audioeq.controller;

import com.audioeq.dto.AudioChunk;
import com.audioeq.dto.TranscriptionResponse;
import com.audioeq.service.TranscriptionService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/audio")
@CrossOrigin(origins = "*")
public class AudioStreamController {

    private static final Logger log = LoggerFactory.getLogger(AudioStreamController.class);
    private final TranscriptionService transcriptionService;
    
    public AudioStreamController(@Qualifier("geminiStreamingService") TranscriptionService transcriptionService) {
        this.transcriptionService = transcriptionService;
    }

    @PostMapping(value = "/stream", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Flux<ServerSentEvent<TranscriptionResponse>> streamAudioSSE(
            @RequestHeader(value = "X-Session-Id", required = false) String sessionId,
            @RequestBody Flux<ByteBuffer> audioStream) {
        
        if (sessionId == null || sessionId.isEmpty()) {
            sessionId = UUID.randomUUID().toString();
        }
        
        final String finalSessionId = sessionId;
        log.info("Starting SSE audio stream for session: {}", finalSessionId);
        
        return transcriptionService.streamTranscription(finalSessionId, audioStream)
                .map(response -> ServerSentEvent.<TranscriptionResponse>builder()
                        .data(response)
                        .event("transcription")
                        .id(String.valueOf(response.getTimestamp()))
                        .build())
                .concatWith(Mono.just(ServerSentEvent.<TranscriptionResponse>builder()
                        .event("complete")
                        .data(new TranscriptionResponse("", finalSessionId, false, 
                                                         System.currentTimeMillis(), true))
                        .build()))
                .onErrorResume(error -> {
                    log.error("Error in SSE stream: {}", error.getMessage());
                    return Flux.just(ServerSentEvent.<TranscriptionResponse>builder()
                            .event("error")
                            .data(new TranscriptionResponse(
                                "Error: " + error.getMessage(),
                                finalSessionId,
                                false,
                                System.currentTimeMillis(),
                                false
                            ))
                            .build());
                });
    }

    @PostMapping(value = "/chunk", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Mono<TranscriptionResponse> processAudioChunk(@RequestBody AudioChunk chunk) {
        log.debug("Processing audio chunk for session: {}", chunk.getSessionId());
        
        ByteBuffer buffer = ByteBuffer.wrap(chunk.getData());
        
        return transcriptionService.streamTranscription(chunk.getSessionId(), Flux.just(buffer))
                .next()
                .defaultIfEmpty(new TranscriptionResponse(
                    "",
                    chunk.getSessionId(),
                    true,
                    System.currentTimeMillis(),
                    false
                ));
    }

    @GetMapping("/health")
    public Mono<Map<String, String>> health() {
        return Mono.just(Map.of(
            "status", "UP",
            "service", "Audio EQ Streaming Service",
            "timestamp", String.valueOf(System.currentTimeMillis())
        ));
    }
}
