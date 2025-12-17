package com.audioeq.service;

import com.audioeq.dto.TranscriptionResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;

/**
 * AssemblyAI transcription service
 * Free tier: 5 hours/month of transcription
 * No credit card required for free tier
 * Get API key at: https://www.assemblyai.com/app/account
 * API docs: https://www.assemblyai.com/docs/
 */
@Service("assemblyAIService")
public class AssemblyAIService implements TranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(AssemblyAIService.class);
    private static final String ASSEMBLYAI_BASE_URL = "https://api.assemblyai.com/v2";
    
    private final String apiKey;
    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    
    // Store active streaming sessions - accumulate audio chunks
    private final Map<String, AtomicReference<byte[]>> sessionAudioBuffers = new HashMap<>();
    private final Map<String, AtomicReference<StringBuilder>> sessionTextBuffers = new HashMap<>();

    public AssemblyAIService(WebClient.Builder webClientBuilder, ObjectMapper objectMapper,
                            @Value("${assemblyai.api.key:${ASSEMBLYAI_API_KEY:your-api-key-here}}") String apiKey) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.webClient = webClientBuilder
                .baseUrl(ASSEMBLYAI_BASE_URL)
                .defaultHeader(HttpHeaders.AUTHORIZATION, apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(10 * 1024 * 1024))
                .build();
        
        boolean hasApiKey = apiKey != null && !apiKey.equals("your-api-key-here") && !apiKey.isEmpty();
        log.info("AssemblyAI service initialized. API key configured: {}", hasApiKey ? "Yes" : "No (using placeholder)");
        if (!hasApiKey) {
            log.warn("⚠️  Please set ASSEMBLYAI_API_KEY in your .env file or environment variables");
            log.warn("   Get free API key at: https://www.assemblyai.com/app/account");
        }
    }

    @Override
    public Flux<TranscriptionResponse> streamTranscription(String sessionId, Flux<ByteBuffer> audioChunks) {
        log.info("Starting AssemblyAI streaming transcription for session: {}", sessionId);
        
        // Initialize session buffers
        sessionAudioBuffers.put(sessionId, new AtomicReference<>(new byte[0]));
        sessionTextBuffers.put(sessionId, new AtomicReference<>(new StringBuilder()));
        
        // Accumulate audio chunks and process periodically
        return audioChunks
                .publishOn(Schedulers.boundedElastic())
                .doOnNext(chunk -> {
                    // Accumulate audio data
                    AtomicReference<byte[]> audioBuffer = sessionAudioBuffers.get(sessionId);
                    if (audioBuffer != null) {
                        byte[] existing = audioBuffer.get();
                        byte[] chunkBytes = new byte[chunk.remaining()];
                        chunk.get(chunkBytes);
                        byte[] combined = new byte[existing.length + chunkBytes.length];
                        System.arraycopy(existing, 0, combined, 0, existing.length);
                        System.arraycopy(chunkBytes, 0, combined, existing.length, chunkBytes.length);
                        audioBuffer.set(combined);
                    }
                })
                .buffer(Duration.ofSeconds(3)) // Process every 3 seconds
                .flatMap(bufferedChunks -> {
                    AtomicReference<byte[]> audioBuffer = sessionAudioBuffers.get(sessionId);
                    if (audioBuffer == null || audioBuffer.get().length == 0) {
                        return Flux.empty();
                    }
                    byte[] audioData = audioBuffer.get();
                    // Clear buffer after processing
                    audioBuffer.set(new byte[0]);
                    return processAudioChunk(sessionId, audioData);
                }, 1)
                .timeout(Duration.ofSeconds(30))
                .onErrorResume(error -> {
                    log.error("Error in AssemblyAI transcription for session {}: {}", sessionId, error.getMessage());
                    return Flux.just(createErrorResponse(sessionId, error.getMessage()));
                })
                .doOnComplete(() -> {
                    log.info("AssemblyAI streaming completed for session: {}", sessionId);
                    cleanupSession(sessionId);
                })
                .doOnCancel(() -> {
                    log.info("AssemblyAI streaming cancelled for session: {}", sessionId);
                    cleanupSession(sessionId);
                });
    }

    private Mono<TranscriptionResponse> processAudioChunk(String sessionId, byte[] audioBytes) {
        try {
            if (audioBytes.length == 0) {
                return Mono.just(createEmptyResponse(sessionId));
            }
            
            log.debug("Processing audio chunk for AssemblyAI, size: {} bytes", audioBytes.length);
            
            // AssemblyAI requires uploading audio first, then using the URL
            // Step 1: Upload audio file to get a URL
            return uploadAudioToAssemblyAI(audioBytes)
                    .flatMap(audioUrl -> {
                        // Step 2: Submit transcription request with audio URL
                        // AssemblyAI requires ONLY audio_url in the request body
                        // All other parameters are optional and should be omitted if not needed
                        Map<String, Object> requestBody = new HashMap<>();
                        requestBody.put("audio_url", audioUrl);
                        
                        log.debug("Submitting transcription request with audio URL: {}", audioUrl);
                        log.debug("Request body: {}", requestBody);
                        
                        return webClient.post()
                                .uri("/transcript")
                                .header(HttpHeaders.AUTHORIZATION, apiKey)
                                .body(BodyInserters.fromValue(requestBody))
                                .retrieve()
                                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(), response -> {
                                    return response.bodyToMono(String.class)
                                            .flatMap(errorBody -> {
                                                log.error("AssemblyAI API error {}: {}", response.statusCode(), errorBody);
                                                try {
                                                    JsonNode errorNode = objectMapper.readTree(errorBody);
                                                    String errorMsg = errorNode.has("error") 
                                                        ? errorNode.path("error").asText("Unknown error")
                                                        : errorBody;
                                                    return Mono.error(new RuntimeException("AssemblyAI: " + errorMsg));
                                                } catch (Exception e) {
                                                    return Mono.error(new RuntimeException("AssemblyAI API error: " + response.statusCode() + " - " + errorBody));
                                                }
                                            });
                                })
                                .bodyToMono(String.class)
                                .doOnNext(response -> log.debug("AssemblyAI transcript response: {}", response))
                                .flatMap(response -> {
                                    try {
                                        JsonNode root = objectMapper.readTree(response);
                                        
                                        if (root.has("error")) {
                                            String error = root.path("error").asText("Unknown error");
                                            log.error("AssemblyAI API error: {}", error);
                                            return Mono.just(createErrorResponse(sessionId, "AssemblyAI: " + error));
                                        }
                                        
                                        String transcriptId = root.path("id").asText("");
                                        if (transcriptId.isEmpty()) {
                                            return Mono.just(createEmptyResponse(sessionId));
                                        }
                                        
                                        // Poll for transcription result
                                        return pollForTranscription(sessionId, transcriptId);
                                    } catch (Exception e) {
                                        log.error("Error parsing transcript response: {}", e.getMessage());
                                        return Mono.just(createErrorResponse(sessionId, "Failed to parse response"));
                                    }
                                });
                    })
                    .defaultIfEmpty(createEmptyResponse(sessionId))
                    .subscribeOn(Schedulers.boundedElastic());
                    
        } catch (Exception e) {
            log.error("Error processing audio chunk: {}", e.getMessage(), e);
            return Mono.just(createErrorResponse(sessionId, e.getMessage()));
        }
    }
    
    /**
     * Upload audio bytes to AssemblyAI and get back a URL
     * AssemblyAI expects raw binary data in the request body
     */
    private Mono<String> uploadAudioToAssemblyAI(byte[] audioBytes) {
        log.debug("Uploading {} bytes to AssemblyAI /upload endpoint", audioBytes.length);
        
        DataBufferFactory bufferFactory = new DefaultDataBufferFactory();
        DataBuffer buffer = bufferFactory.wrap(audioBytes);
        
        return webClient.post()
                .uri("/upload")
                .header(HttpHeaders.AUTHORIZATION, apiKey)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(BodyInserters.fromDataBuffers(Mono.just(buffer)))
                .retrieve()
                .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(), response -> {
                    return response.bodyToMono(String.class)
                            .flatMap(errorBody -> {
                                log.error("AssemblyAI upload error {}: {}", response.statusCode(), errorBody);
                                return Mono.error(new RuntimeException("AssemblyAI upload failed: " + response.statusCode() + " - " + errorBody));
                            });
                })
                .bodyToMono(String.class)
                .doOnNext(response -> log.debug("AssemblyAI upload response: {}", response))
                .flatMap(response -> {
                    try {
                        JsonNode root = objectMapper.readTree(response);
                        String uploadUrl = root.path("upload_url").asText("");
                        if (uploadUrl.isEmpty()) {
                            log.error("No upload_url in response: {}", response);
                            return Mono.error(new RuntimeException("No upload URL returned from AssemblyAI"));
                        }
                        log.info("✅ Audio uploaded successfully, URL: {}", uploadUrl);
                        return Mono.just(uploadUrl);
                    } catch (Exception e) {
                        log.error("Error parsing upload response: {}", e.getMessage());
                        return Mono.error(new RuntimeException("Failed to parse upload response"));
                    }
                });
    }
    
    private Mono<TranscriptionResponse> pollForTranscription(String sessionId, String transcriptId) {
        return webClient.get()
                .uri("/transcript/" + transcriptId)
                .header(HttpHeaders.AUTHORIZATION, apiKey)
                .retrieve()
                .bodyToMono(String.class)
                .flatMap(response -> {
                    try {
                        JsonNode root = objectMapper.readTree(response);
                        String status = root.path("status").asText("");
                        
                        if ("completed".equals(status)) {
                            String text = root.path("text").asText("");
                            if (!text.isEmpty()) {
                                // Update session buffer
                                AtomicReference<StringBuilder> textBuffer = sessionTextBuffers.get(sessionId);
                                if (textBuffer != null) {
                                    textBuffer.get().append(text).append(" ");
                                }
                                
                                log.info("✅ AssemblyAI transcription for session {}: '{}'", sessionId, text);
                                
                                return Mono.just(new TranscriptionResponse(
                                    text,
                                    sessionId,
                                    true, // Partial (we'll get more)
                                    System.currentTimeMillis(),
                                    false
                                ));
                            }
                        } else if ("error".equals(status)) {
                            String error = root.path("error").asText("Unknown error");
                            log.error("AssemblyAI transcription error: {}", error);
                            return Mono.just(createErrorResponse(sessionId, error));
                        }
                        // Still processing (queued, processing)
                        return Mono.just(createEmptyResponse(sessionId));
                    } catch (Exception e) {
                        log.error("Error parsing transcription response: {}", e.getMessage());
                        return Mono.just(createEmptyResponse(sessionId));
                    }
                })
                .delayElement(Duration.ofMillis(500)) // Poll every 500ms
                .subscribeOn(Schedulers.boundedElastic());
    }

    private void cleanupSession(String sessionId) {
        sessionAudioBuffers.remove(sessionId);
        sessionTextBuffers.remove(sessionId);
    }

    private TranscriptionResponse createEmptyResponse(String sessionId) {
        return new TranscriptionResponse("", sessionId, true, System.currentTimeMillis(), false);
    }

    private TranscriptionResponse createErrorResponse(String sessionId, String errorMessage) {
        return new TranscriptionResponse("Error: " + errorMessage, sessionId, false, System.currentTimeMillis(), false);
    }
}
