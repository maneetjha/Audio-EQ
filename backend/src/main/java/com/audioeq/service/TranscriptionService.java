package com.audioeq.service;

import com.audioeq.dto.TranscriptionResponse;
import reactor.core.publisher.Flux;

import java.nio.ByteBuffer;

/**
 * Interface for transcription services
 */
public interface TranscriptionService {
    /**
     * Stream audio chunks and receive transcription responses
     * @param sessionId Unique session identifier
     * @param audioChunks Stream of audio data chunks
     * @return Stream of transcription responses
     */
    Flux<TranscriptionResponse> streamTranscription(String sessionId, Flux<ByteBuffer> audioChunks);
}

