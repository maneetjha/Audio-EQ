package com.audioeq.service;

import com.audioeq.config.GeminiConfig;
import com.audioeq.dto.TranscriptionResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

@Service("geminiStreamingService")
public class GeminiStreamingService implements TranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(GeminiStreamingService.class);
    private final GeminiConfig geminiConfig;
    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    
    private final Map<String, AtomicReference<StringBuilder>> sessionBuffers = new HashMap<>();
    private final Map<String, StringBuilder> jsonAccumulators = new HashMap<>();

    public GeminiStreamingService(GeminiConfig geminiConfig, WebClient webClient, ObjectMapper objectMapper) {
        this.geminiConfig = geminiConfig;
        this.objectMapper = objectMapper;
        this.webClient = webClient.mutate()
                .baseUrl(geminiConfig.getBaseUrl())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(10 * 1024 * 1024))
                .build();
    }

    @Override
    public Flux<TranscriptionResponse> streamTranscription(String sessionId, Flux<ByteBuffer> audioChunks) {
        log.info("Starting streaming transcription for session: {}", sessionId);
        
        sessionBuffers.put(sessionId, new AtomicReference<>(new StringBuilder()));
        jsonAccumulators.put(sessionId, new StringBuilder());
        
        return audioChunks
                .publishOn(Schedulers.boundedElastic())
                .flatMap(chunk -> processAudioChunk(sessionId, chunk), 1)
                .timeout(Duration.ofMillis(geminiConfig.getStreaming().getTimeout()))
                .onErrorResume(error -> {
                    log.error("Error in streaming transcription for session {}: {}", sessionId, error.getMessage());
                    return Flux.just(createErrorResponse(sessionId, error.getMessage()));
                })
                .doOnComplete(() -> {
                    log.info("Streaming completed for session: {}", sessionId);
                    sessionBuffers.remove(sessionId);
                    jsonAccumulators.remove(sessionId);
                })
                .doOnCancel(() -> {
                    log.info("Streaming cancelled for session: {}", sessionId);
                    sessionBuffers.remove(sessionId);
                    jsonAccumulators.remove(sessionId);
                });
    }

    private Mono<TranscriptionResponse> processAudioChunk(String sessionId, ByteBuffer chunk) {
        try {
            byte[] audioBytes = new byte[chunk.remaining()];
            chunk.get(audioBytes);
            String base64Audio = Base64.getEncoder().encodeToString(audioBytes);
            
            Map<String, Object> requestBody = new HashMap<>();
            
            List<Map<String, Object>> parts = new ArrayList<>();
            parts.add(Map.of("text", "What is being said in this audio? Transcribe the speech."));
            parts.add(Map.of("inline_data", Map.of(
                "mime_type", "audio/webm;codecs=opus",
                "data", base64Audio
            )));
            
            log.debug("Sending audio with MIME type: audio/webm;codecs=opus, size: {} bytes", audioBytes.length);
            
            requestBody.put("contents", new Object[]{
                Map.of("parts", parts)
            });
            
            requestBody.put("generationConfig", Map.of(
                "temperature", 0.1,
                "maxOutputTokens", 8192
            ));
            
            log.debug("Request payload size: {} bytes, audio data size: {} bytes", 
                     base64Audio.length(), audioBytes.length);
            
            final String modelName;
            String configModel = geminiConfig.getModel();
            if (configModel.startsWith("models/")) {
                modelName = configModel.substring(7);
            } else {
                modelName = configModel;
            }
            
            log.debug("Sending request to Gemini API for session: {}, model: {}, audio size: {} bytes", 
                     sessionId, modelName, audioBytes.length);
            
            try {
                String requestJson = objectMapper.writeValueAsString(requestBody);
                log.debug("Gemini API request (first 500 chars): {}", 
                         requestJson.length() > 500 ? requestJson.substring(0, 500) + "..." : requestJson);
            } catch (Exception e) {
                log.debug("Could not serialize request for logging");
            }
            
            return webClient.post()
                    .uri("/models/{model}:streamGenerateContent?key={key}", 
                         modelName, 
                         geminiConfig.getKey())
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                    .body(BodyInserters.fromValue(requestBody))
                    .retrieve()
                    .onStatus(status -> status.is4xxClientError() || status.is5xxServerError(), 
                             response -> {
                                 log.error("Gemini API error: {}", response.statusCode());
                                 return response.bodyToMono(String.class)
                                         .defaultIfEmpty("No error body")
                                         .flatMap(body -> {
                                             log.error("Error response body: {}", body);
                                             return Mono.error(new RuntimeException(
                                                 response.statusCode() + " Bad Request" + 
                                                 " from POST " + geminiConfig.getBaseUrl() + "/models/" + modelName + 
                                                 ":streamGenerateContent. Response: " + body));
                                         });
                             })
                    .bodyToFlux(String.class)
                    .collectList()
                    .flatMapMany(lines -> {
                        String accumulatedJson = String.join("", lines);
                        log.debug("Accumulated JSON from {} lines, total length: {}", lines.size(), accumulatedJson.length());
                        return parseAccumulatedGeminiResponse(sessionId, accumulatedJson);
                    })
                    .next()
                    .defaultIfEmpty(createEmptyResponse(sessionId))
                    .subscribeOn(Schedulers.boundedElastic());
                    
        } catch (Exception e) {
            log.error("Error processing audio chunk: {}", e.getMessage(), e);
            return Mono.just(createErrorResponse(sessionId, e.getMessage()));
        }
    }

    private Flux<TranscriptionResponse> parseAccumulatedGeminiResponse(String sessionId, String accumulatedJson) {
        try {
            List<TranscriptionResponse> responses = new ArrayList<>();
            
            String json = accumulatedJson.trim();
            if (json.startsWith("[")) {
                json = json.substring(1);
            }
            if (json.endsWith("]")) {
                json = json.substring(0, json.length() - 1);
            }
            json = json.trim();
            
            int startIdx = 0;
            while (startIdx < json.length()) {
                int objStart = json.indexOf('{', startIdx);
                if (objStart == -1) break;
                
                int braceCount = 0;
                int objEnd = -1;
                for (int i = objStart; i < json.length(); i++) {
                    char c = json.charAt(i);
                    if (c == '{') braceCount++;
                    if (c == '}') {
                        braceCount--;
                        if (braceCount == 0) {
                            objEnd = i + 1;
                            break;
                        }
                    }
                }
                
                if (objEnd == -1) {
                    break;
                }
                
                String jsonObject = json.substring(objStart, objEnd);
                log.debug("Parsing JSON object: {}", jsonObject.length() > 300 ? jsonObject.substring(0, 300) + "..." : jsonObject);
                
                try {
                    List<TranscriptionResponse> parsedResponses = parseGeminiResponse(sessionId, jsonObject)
                            .collectList()
                            .block(Duration.ofSeconds(2));
                    if (parsedResponses != null && !parsedResponses.isEmpty()) {
                        responses.addAll(parsedResponses);
                        log.info("✅ Successfully parsed {} response(s) from JSON object", parsedResponses.size());
                    }
                } catch (Exception e) {
                    log.warn("Error parsing JSON object: {}", e.getMessage());
                }
                
                startIdx = objEnd;
                while (startIdx < json.length() && (json.charAt(startIdx) == ',' || Character.isWhitespace(json.charAt(startIdx)))) {
                    startIdx++;
                }
            }
            
            if (responses.isEmpty()) {
                log.debug("No responses extracted from accumulated JSON");
                return Flux.empty();
            }
            
            log.info("✅ Extracted {} transcription responses from accumulated JSON", responses.size());
            return Flux.fromIterable(responses);
            
        } catch (Exception e) {
            log.error("Error parsing accumulated JSON: {}", e.getMessage(), e);
            return Flux.empty();
        }
    }
    
    private Flux<TranscriptionResponse> parseGeminiResponse(String sessionId, String response) {
        try {
            String jsonData = response.trim();
            
            if (jsonData.isEmpty() || jsonData.equals("[") || jsonData.equals("]") || 
                jsonData.equals(",") || jsonData.equals("[{") || jsonData.equals("}]")) {
                return Flux.empty();
            }
            
            if (jsonData.startsWith("data: ")) {
                jsonData = jsonData.substring(6).trim();
            }
            
            if (jsonData.equals("[DONE]") || jsonData.equals("\"[DONE]\"")) {
                return Flux.just(createCompleteResponse(sessionId));
            }
            
            if (jsonData.startsWith("[")) {
                jsonData = jsonData.substring(1);
            }
            if (jsonData.endsWith("]")) {
                jsonData = jsonData.substring(0, jsonData.length() - 1);
            }
            if (jsonData.startsWith(",")) {
                jsonData = jsonData.substring(1);
            }
            if (jsonData.endsWith(",")) {
                jsonData = jsonData.substring(0, jsonData.length() - 1);
            }
            jsonData = jsonData.trim();
            
            if (jsonData.isEmpty() || !jsonData.startsWith("{")) {
                return Flux.empty();
            }
            
            JsonNode root;
            try {
                root = objectMapper.readTree(jsonData);
            } catch (Exception parseError) {
                log.debug("Skipping incomplete JSON chunk: {}", jsonData.length() > 100 ? jsonData.substring(0, 100) + "..." : jsonData);
                return Flux.empty();
            }
            
            if (root.has("error")) {
                JsonNode error = root.path("error");
                String errorMessage = error.path("message").asText("Unknown error");
                int errorCode = error.path("code").asInt(0);
                log.error("Gemini API returned error {}: {}", errorCode, errorMessage);
                return Flux.just(createErrorResponse(sessionId, "Error " + errorCode + ": " + errorMessage));
            }
            
            JsonNode candidates = root.path("candidates");
            
            if (candidates.isArray() && candidates.size() > 0) {
                JsonNode candidate = candidates.get(0);
                
                String finishReason = candidate.path("finishReason").asText("");
                if ("STOP".equals(finishReason)) {
                    JsonNode content = candidate.path("content");
                    JsonNode parts = content.path("parts");
                    if (parts.isArray() && parts.size() > 0) {
                        String text = parts.get(0).path("text").asText("");
                        if (!text.isEmpty()) {
                            return Flux.just(new TranscriptionResponse(
                                text,
                                sessionId,
                                false,
                                System.currentTimeMillis(),
                                true
                            ));
                        }
                    }
                    return Flux.just(createCompleteResponse(sessionId));
                }
                
                JsonNode content = candidate.path("content");
                JsonNode parts = content.path("parts");
                
                if (parts.isArray() && parts.size() > 0) {
                    StringBuilder allText = new StringBuilder();
                    for (int i = 0; i < parts.size(); i++) {
                        JsonNode part = parts.get(i);
                        String text = part.path("text").asText("");
                        if (!text.isEmpty()) {
                            allText.append(text).append(" ");
                        }
                    }
                    
                    String combinedText = allText.toString().trim();
                    if (!combinedText.isEmpty()) {
                        AtomicReference<StringBuilder> buffer = sessionBuffers.get(sessionId);
                        if (buffer != null) {
                            buffer.get().append(combinedText);
                        }
                        
                        log.info("✅ Transcription for session {}: '{}'", sessionId, combinedText);
                        
                        return Flux.just(new TranscriptionResponse(
                            combinedText,
                            sessionId,
                            true,
                            System.currentTimeMillis(),
                            false
                        ));
                    } else {
                        log.warn("⚠️ Empty text in all parts for session {}. Response structure: {}", 
                                sessionId, root.toString().substring(0, Math.min(500, root.toString().length())));
                    }
                } else {
                    log.warn("⚠️ No parts found in response for session {}. Response: {}", 
                            sessionId, root.toString().substring(0, Math.min(500, root.toString().length())));
                }
            }
            
            return Flux.empty();
        } catch (Exception e) {
            log.error("Error parsing Gemini response: {}", e.getMessage());
            log.debug("Response was: {}", response);
            return Flux.empty();
        }
    }

    private TranscriptionResponse createEmptyResponse(String sessionId) {
        return new TranscriptionResponse("", sessionId, true, System.currentTimeMillis(), false);
    }

    private TranscriptionResponse createErrorResponse(String sessionId, String error) {
        return new TranscriptionResponse(
            "Error: " + error,
            sessionId,
            false,
            System.currentTimeMillis(),
            false
        );
    }

    private TranscriptionResponse createCompleteResponse(String sessionId) {
        AtomicReference<StringBuilder> buffer = sessionBuffers.get(sessionId);
        String fullText = buffer != null ? buffer.get().toString() : "";
        
        return new TranscriptionResponse(
            fullText,
            sessionId,
            false,
            System.currentTimeMillis(),
            true
        );
    }

    public String getAccumulatedTranscription(String sessionId) {
        AtomicReference<StringBuilder> buffer = sessionBuffers.get(sessionId);
        return buffer != null ? buffer.get().toString() : "";
    }
}
