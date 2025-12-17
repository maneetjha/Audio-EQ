package com.audioeq.dto;

public class AudioChunk {
    private byte[] data;
    private String sessionId;
    private long timestamp;
    private int sequenceNumber;
    private boolean isLastChunk = false;

    public AudioChunk() {
    }

    public AudioChunk(byte[] data, String sessionId, long timestamp, int sequenceNumber, boolean isLastChunk) {
        this.data = data;
        this.sessionId = sessionId;
        this.timestamp = timestamp;
        this.sequenceNumber = sequenceNumber;
        this.isLastChunk = isLastChunk;
    }

    public byte[] getData() {
        return data;
    }

    public void setData(byte[] data) {
        this.data = data;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public int getSequenceNumber() {
        return sequenceNumber;
    }

    public void setSequenceNumber(int sequenceNumber) {
        this.sequenceNumber = sequenceNumber;
    }

    public boolean isLastChunk() {
        return isLastChunk;
    }

    public void setLastChunk(boolean lastChunk) {
        isLastChunk = lastChunk;
    }
}

