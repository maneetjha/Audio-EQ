# Audio EQ - Real-Time Audio Transcription

A modern web application for real-time audio visualization and speech-to-text transcription. Features a beautiful circular audio visualizer and live transcription powered by Google's Gemini API.

## Features

- **Real-Time Audio Visualization**: Circular frequency analyzer with smooth animations
- **Live Transcription**: Speech-to-text using Google Gemini API
- **WebSocket Streaming**: Low-latency bidirectional communication
- **Modern UI**: Glassmorphism design with responsive layout
- **Microphone Control**: Toggle recording on/off with visual feedback

## Tech Stack

### Frontend

- Vanilla JavaScript (ES6+)
- Web Audio API for audio processing
- Canvas API for visualization
- SockJS + STOMP for WebSocket communication
- Modern CSS with glassmorphism effects

### Backend

- Spring Boot 3.2.0
- Spring WebFlux for reactive streaming
- WebSocket (STOMP) support
- Google Gemini API integration
- Maven for dependency management

## Prerequisites

- Java 17 or higher
- Maven 3.6+
- Modern web browser (Chrome, Firefox, Edge, Safari)
- Google Gemini API key ([Get one here](https://aistudio.google.com/app/apikey))

## Quick Start

### 1. Clone the Repository

```bash
git clone <repository-url>
cd Audio-EQ
```

### 2. Configure Backend

Navigate to the backend directory and set up your API key:

```bash
cd backend
cp env.example .env
```

Edit `.env` and add your Gemini API key:

```bash
GEMINI_API_KEY=your-gemini-api-key-here
```

### 3. Start the Backend

```bash
mvn spring-boot:run
```

The backend will start on `http://localhost:8080`

### 4. Open the Frontend

Open `frontend/index.html` in your web browser, or use a local server:

```bash
cd frontend
python -m http.server 8000
```

Then navigate to `http://localhost:8000`

### 5. Start Transcribing

1. Click "Initialize Microphone"
2. Allow microphone access when prompted
3. Start speaking - you'll see the visualization and transcription appear in real-time

## Project Structure

```
Audio-EQ/
├── frontend/
│   ├── index.html          # Main HTML file
│   ├── styles.css          # Styling and animations
│   └── script.js           # Audio processing and WebSocket logic
├── backend/
│   ├── src/
│   │   └── main/
│   │       ├── java/
│   │       │   └── com/audioeq/
│   │       │       ├── AudioEqApplication.java
│   │       │       ├── config/          # Configuration classes
│   │       │       ├── controller/      # REST and WebSocket controllers
│   │       │       ├── dto/             # Data transfer objects
│   │       │       └── service/         # Transcription services
│   │       └── resources/
│   │           └── application.yml      # Application configuration
│   ├── pom.xml             # Maven dependencies
│   └── .env                # Environment variables (create from env.example)
└── README.md
```

## Configuration

### Backend Configuration

Edit `backend/src/main/resources/application.yml` to customize:

- Server port (default: 8080)
- Gemini API model
- WebSocket buffer sizes
- Audio processing parameters

### Frontend Configuration

Edit `frontend/script.js` to change:

- Backend URL (default: `http://localhost:8080`)
- Audio chunk interval (default: 7 seconds)
- Visualization parameters (FFT size, colors, etc.)

## API Endpoints

### WebSocket

- **Connection**: `ws://localhost:8080/ws`
- **Send Audio**: `/app/audio/stream`
- **Receive Transcription**: `/topic/transcription/{sessionId}`

### REST API

- **Health Check**: `GET /api/audio/health`
- **Send Audio Chunk**: `POST /api/audio/chunk`
- **Stream Audio (SSE)**: `POST /api/audio/stream`

## Troubleshooting

### Microphone Not Working

- Ensure browser permissions are granted
- Check that no other application is using the microphone
- Try refreshing the page and allowing permissions again

### No Transcription Appearing

- Verify your Gemini API key is set correctly in `.env`
- Check browser console for errors
- Ensure backend is running on port 8080
- Check backend logs for API errors

### WebSocket Connection Failed

- The app automatically falls back to REST API
- Check that backend is running
- Verify firewall isn't blocking port 8080

### Quota Exceeded Errors

- Google Gemini API has rate limits on free tier
- Wait for quota reset or upgrade your API plan
- Reduce chunk frequency in `script.js` (increase `STOMP_MIN_INTERVAL`)

## Development

### Building the Backend

```bash
cd backend
mvn clean package
```

### Running Tests

```bash
mvn test
```

### Code Style

The codebase follows clean code principles:

- Minimal comments (code should be self-documenting)
- Descriptive variable and function names
- Consistent formatting
- Error handling throughout

## Browser Compatibility

- Chrome/Edge 90+
- Firefox 88+
- Safari 14+
- Opera 76+

Requires Web Audio API and MediaRecorder support.

## License

This project is open source and available for personal and commercial use.

## Contributing

Contributions are welcome! Please feel free to submit a Pull Request.

## Support

For issues and questions:

1. Check the troubleshooting section
2. Review backend logs for detailed error messages
3. Check browser console for frontend errors
4. Verify API key is valid and has quota remaining

---

Built with ❤️ using Spring Boot and vanilla JavaScript
