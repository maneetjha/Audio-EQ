package com.audioeq.dto;

public class TranscriptionResponse {
    private String text;
    private String sessionId;
    private boolean isPartial;
    private long timestamp;
    private boolean isComplete = false;

    public TranscriptionResponse() {
    }

    public TranscriptionResponse(String text, String sessionId, boolean isPartial, long timestamp, boolean isComplete) {
        this.text = text;
        this.sessionId = sessionId;
        this.isPartial = isPartial;
        this.timestamp = timestamp;
        this.isComplete = isComplete;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public boolean isPartial() {
        return isPartial;
    }

    public void setPartial(boolean partial) {
        isPartial = partial;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public boolean isComplete() {
        return isComplete;
    }

    public void setComplete(boolean complete) {
        isComplete = complete;
    }
}

