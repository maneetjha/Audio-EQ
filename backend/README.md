# Audio EQ Backend

Spring Boot backend service for real-time audio transcription using Google Gemini API.

## Quick Start

1. Copy environment file:
   ```bash
   cp env.example .env
   ```

2. Add your Gemini API key to `.env`:
   ```bash
   GEMINI_API_KEY=your-api-key-here
   ```

3. Run the application:
   ```bash
   mvn spring-boot:run
   ```

The service will start on `http://localhost:8080`

## Configuration

Edit `src/main/resources/application.yml` to customize:
- Server port
- Gemini API model
- WebSocket settings
- Audio processing parameters

## API Endpoints

- **WebSocket**: `ws://localhost:8080/ws`
- **Health Check**: `GET /api/audio/health`
- **Audio Chunk**: `POST /api/audio/chunk`
- **Stream Audio**: `POST /api/audio/stream`

For detailed documentation, see the main [README.md](../README.md) in the project root.
