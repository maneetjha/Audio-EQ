package com.audioeq.controller;

import com.audioeq.dto.AudioChunk;
import com.audioeq.dto.TranscriptionResponse;
import com.audioeq.service.TranscriptionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Flux;

import java.nio.ByteBuffer;

@Controller
public class WebSocketAudioController {

    private static final Logger log = LoggerFactory.getLogger(WebSocketAudioController.class);
    private final TranscriptionService transcriptionService;
    private final SimpMessagingTemplate messagingTemplate;

    public WebSocketAudioController(
            @Qualifier("geminiStreamingService") TranscriptionService transcriptionService,
            SimpMessagingTemplate messagingTemplate) {
        this.transcriptionService = transcriptionService;
        this.messagingTemplate = messagingTemplate;
    }

    @MessageMapping("/audio/stream")
    public void handleAudioStream(@Payload AudioChunk chunk) {
        log.info("Received audio chunk for session: {}, sequence: {}, data size: {}", 
                  chunk.getSessionId(), chunk.getSequenceNumber(), 
                  chunk.getData() != null ? chunk.getData().length : 0);
        
        try {
            ByteBuffer buffer = ByteBuffer.wrap(chunk.getData());
            
            transcriptionService.streamTranscription(chunk.getSessionId(), Flux.just(buffer))
                    .subscribe(
                        response -> {
                            log.debug("Sending transcription response for session: {}, text: {}", 
                                     chunk.getSessionId(), response.getText());
                            messagingTemplate.convertAndSend(
                                "/topic/transcription/" + chunk.getSessionId(),
                                response
                            );
                        },
                        error -> {
                            log.error("Error processing audio stream for session {}: {}", 
                                     chunk.getSessionId(), error.getMessage(), error);
                            TranscriptionResponse errorResponse = new TranscriptionResponse(
                                "Error: " + error.getMessage(),
                                chunk.getSessionId(),
                                false,
                                System.currentTimeMillis(),
                                false
                            );
                            messagingTemplate.convertAndSend(
                                "/topic/transcription/" + chunk.getSessionId(),
                                errorResponse
                            );
                        }
                    );
        } catch (Exception e) {
            log.error("Error handling audio chunk: {}", e.getMessage(), e);
            TranscriptionResponse errorResponse = new TranscriptionResponse(
                "Error processing chunk: " + e.getMessage(),
                chunk.getSessionId(),
                false,
                System.currentTimeMillis(),
                false
            );
            messagingTemplate.convertAndSend(
                "/topic/transcription/" + chunk.getSessionId(),
                errorResponse
            );
        }
    }
}
