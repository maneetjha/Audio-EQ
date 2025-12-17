let audioContext;
let analyser;
let dataArray;
let bufferLength;
let animationFrameId;
let mediaStream;
let isMicActive = false;
let processorNode;
let websocket;
let sessionId;

let canvas;
let ctx;
let statusEl;
let startButton;
let transcriptionOutput;

const BACKEND_URL = 'http://localhost:8080';
const WS_URL = 'http://localhost:8080/ws';

const FFT_SIZE = 512;
const BASE_RADIUS = 60;
const MAX_MAGNITUDE = 180;
const SMOOTHING = 0.88;
const BARS_TO_USE = 128;

document.addEventListener('DOMContentLoaded', function() {
    canvas = document.getElementById('visualization');
    ctx = canvas.getContext('2d');
    statusEl = document.getElementById('status');
    startButton = document.getElementById('startButton');
    transcriptionOutput = document.getElementById('transcription-output');
    
    startButton.addEventListener('click', function() {
        if (isMicActive) {
            stopAudio();
        } else {
            initAudio();
        }
    });
    
    sessionId = generateSessionId();
});

async function initAudio() {
    if (isMicActive) {
        return;
    }
    
    if (audioContext && audioContext.state !== 'closed' && audioContext.state !== 'suspended') {
        if (audioContext.state === 'suspended') {
            await audioContext.resume();
        }
    }

    try {
        if (statusEl) {
            statusEl.innerHTML = '<span class="status-indicator"></span>Requesting microphone access...';
            statusEl.classList.remove('active');
            statusEl.style.color = '';
        }
        if (startButton) {
            startButton.disabled = true;
        }

        if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
            throw new Error('getUserMedia is not supported in this browser');
        }

        mediaStream = await navigator.mediaDevices.getUserMedia({ 
            audio: {
                echoCancellation: true,
                noiseSuppression: true,
                autoGainControl: true
            } 
        });
        
        audioContext = new (window.AudioContext || window.webkitAudioContext)();
        
        if (audioContext.state === 'suspended') {
            await audioContext.resume();
        }
        
        const source = audioContext.createMediaStreamSource(mediaStream);
        analyser = audioContext.createAnalyser();
        
        analyser.fftSize = FFT_SIZE;
        analyser.smoothingTimeConstant = SMOOTHING;
        
        bufferLength = analyser.frequencyBinCount; 
        dataArray = new Uint8Array(bufferLength);
        
        source.connect(analyser); 
        
        isMicActive = true;
        
        if (statusEl) {
            statusEl.innerHTML = '<span class="status-indicator"></span>System ready • Visualization active';
            statusEl.classList.add('active');
        }
        if (startButton) {
            startButton.textContent = "Disable Microphone";
            startButton.classList.add('active');
            startButton.disabled = false;
        }

        resizeCanvas(); 
        window.addEventListener('resize', resizeCanvas);
        render(); 
        
        connectWebSocket();
        setupAudioStreaming();

    } catch (err) {
        console.error("Microphone access error:", err);
        
        let errorMessage = 'Error accessing microphone';
        if (err.name === 'NotAllowedError' || err.name === 'PermissionDeniedError') {
            errorMessage = 'Microphone permission denied. Please allow access and try again.';
        } else if (err.name === 'NotFoundError' || err.name === 'DevicesNotFoundError') {
            errorMessage = 'No microphone found. Please connect a microphone.';
        } else if (err.name === 'NotReadableError' || err.name === 'TrackStartError') {
            errorMessage = 'Microphone is already in use by another application.';
        } else if (err.name === 'OverconstrainedError' || err.name === 'ConstraintNotSatisfiedError') {
            errorMessage = 'Microphone constraints could not be satisfied.';
        } else if (err.message && err.message.includes('getUserMedia')) {
            errorMessage = 'Browser does not support microphone access.';
        }
        
        if (statusEl) {
            statusEl.innerHTML = `<span class="status-indicator" style="background: #f56565;"></span>${errorMessage}`;
            statusEl.style.color = '#f56565';
            statusEl.classList.remove('active');
        }
        if (startButton) {
            startButton.disabled = false;
            startButton.textContent = "Initialize Microphone";
            startButton.classList.remove('active');
        }
        isMicActive = false;
    }
}

function stopAudio() {
    if (animationFrameId) {
        cancelAnimationFrame(animationFrameId);
        animationFrameId = null;
    }
    
    if (processorNode) {
        if (processorNode.disconnect) {
            processorNode.disconnect();
        } else if (processorNode.mediaRecorder && processorNode.mediaRecorder.state !== 'inactive') {
            processorNode.mediaRecorder.stop();
        }
        processorNode = null;
    }
    
    if (websocket) {
        try {
            if (websocket.stompClient && websocket.stompClient.connected) {
                websocket.stompClient.disconnect();
            } else if (websocket.socket) {
                websocket.socket.close();
            } else if (websocket.close && typeof websocket.close === 'function') {
                websocket.close();
            }
        } catch (error) {
            console.error('Error closing WebSocket:', error);
        }
        websocket = null;
    }
    
    if (mediaStream) {
        mediaStream.getTracks().forEach(track => {
            track.stop();
        });
        mediaStream = null;
    }
    
    if (audioContext) {
        audioContext.close().catch(err => {
            console.error("Error closing audio context:", err);
        });
        audioContext = null;
    }
    
    analyser = null;
    dataArray = null;
    
    isMicActive = false;
    
    if (statusEl) {
        statusEl.innerHTML = '<span class="status-indicator"></span>Microphone disabled';
        statusEl.classList.remove('active');
        statusEl.style.color = '';
    }
    
    if (startButton) {
        startButton.textContent = "Initialize Microphone";
        startButton.classList.remove('active');
        startButton.disabled = false;
    }
    
    if (ctx && canvas) {
        ctx.fillStyle = 'rgba(15, 15, 35, 1)';
        ctx.fillRect(0, 0, canvas.width, canvas.height);
    }
    
    if (transcriptionOutput) {
        transcriptionOutput.textContent = '';
    }
}

function resizeCanvas() {
    if (!canvas) return;
    const container = canvas.parentElement;
    if (container) {
        canvas.width = container.clientWidth;
        canvas.height = container.clientHeight;
    }
}

function render() {
    if (!analyser || !dataArray || !ctx || !canvas) {
        return;
    }
    
    animationFrameId = requestAnimationFrame(render);
    
    analyser.getByteFrequencyData(dataArray); 
    
    ctx.fillStyle = 'rgba(15, 15, 35, 0.15)';
    ctx.fillRect(0, 0, canvas.width, canvas.height); 

    const centerX = canvas.width / 2;
    const centerY = canvas.height / 2;

    drawCircularVisualizer(centerX, centerY);
}

function drawCircularVisualizer(cx, cy) {
    const radialGradient = ctx.createRadialGradient(cx, cy, BASE_RADIUS, cx, cy, BASE_RADIUS + MAX_MAGNITUDE);
    radialGradient.addColorStop(0, 'rgba(102, 126, 234, 1)');   
    radialGradient.addColorStop(0.5, 'rgba(139, 156, 255, 0.9)'); 
    radialGradient.addColorStop(1, 'rgba(240, 147, 251, 0.7)');   
    
    const numBars = BARS_TO_USE; 
    const angleStep = (Math.PI * 2) / numBars; 

    ctx.shadowColor = '#667eea'; 
    ctx.shadowBlur = 20;
    ctx.lineWidth = 3; 
    ctx.strokeStyle = 'rgba(102, 126, 234, 0.3)'; 

    drawRing(cx, cy, numBars, angleStep, 0.4); 

    ctx.shadowBlur = 10; 
    ctx.shadowColor = '#8b9cff';
    ctx.lineWidth = 2.5; 
    ctx.strokeStyle = radialGradient; 

    drawRing(cx, cy, numBars, angleStep, 1.0); 

    const centerGradient = ctx.createRadialGradient(cx, cy, 0, cx, cy, BASE_RADIUS * 0.6);
    centerGradient.addColorStop(0, 'rgba(102, 126, 234, 0.15)');
    centerGradient.addColorStop(1, 'rgba(15, 15, 35, 0.8)');
    
    ctx.beginPath();
    ctx.arc(cx, cy, BASE_RADIUS * 0.6, 0, Math.PI * 2);
    ctx.fillStyle = centerGradient;
    ctx.shadowBlur = 0;
    ctx.fill();
    
    ctx.lineWidth = 1.5;
    ctx.strokeStyle = 'rgba(102, 126, 234, 0.5)';
    ctx.stroke();
}

function drawRing(cx, cy, numBars, angleStep, magnitudeFactor) {
    ctx.beginPath();

    for (let i = 0; i < numBars; i++) {
        const magnitude = dataArray[i]; 
        
        const height = (magnitude / 255) * MAX_MAGNITUDE * magnitudeFactor;
        const radius = BASE_RADIUS + height;

        const angle = i * angleStep; 
        
        const x = cx + radius * Math.cos(angle);
        const y = cy + radius * Math.sin(angle);
        
        if (i === 0) {
            ctx.moveTo(x, y); 
        } else {
            ctx.lineTo(x, y); 
        }
    }
    ctx.closePath();
    ctx.stroke();
}

function generateSessionId() {
    return 'session-' + Date.now() + '-' + Math.random().toString(36).substr(2, 9);
}

function connectWebSocket() {
    try {
        console.log('🔌 Attempting to connect to WebSocket:', WS_URL);
        
        if (typeof SockJS === 'undefined' || typeof Stomp === 'undefined') {
            console.warn('⚠️ SockJS or STOMP not loaded. Using REST API fallback instead');
            connectNativeWebSocket();
            return;
        }
        
        const socket = new SockJS(WS_URL);
        const stompClient = Stomp.over(socket);
        
        if (stompClient.debug) {
            stompClient.debug = function(str) {
                if (str && (str.includes('ERROR') || str.includes('error') || str.includes('Failed'))) {
                    console.error('STOMP:', str);
                }
            };
        }
        
        const connectTimeout = setTimeout(() => {
            console.error('⏱️ WebSocket connection timeout after 10 seconds');
            if (statusEl) {
                statusEl.innerHTML = '<span class="status-indicator" style="background: #f59e0b;"></span>Connection timeout • Using REST API';
                statusEl.style.color = '#f59e0b';
            }
            websocket = { useRest: true };
        }, 10000);
        
        stompClient.connect({}, function(frame) {
            clearTimeout(connectTimeout);
            console.log('✅ Connected to backend WebSocket successfully!');
            
            const subscription = stompClient.subscribe('/topic/transcription/' + sessionId, function(message) {
                try {
                    console.log('📝 Received transcription via WebSocket:', message.body);
                    const response = JSON.parse(message.body);
                    handleTranscriptionResponse(response);
                } catch (e) {
                    console.error('❌ Error parsing WebSocket message:', e, message.body);
                }
            });
            
            console.log('✅ Subscribed to /topic/transcription/' + sessionId);
            
            websocket = { socket, stompClient, subscription };
            
            if (statusEl) {
                statusEl.innerHTML = '<span class="status-indicator"></span>Connected to backend • Ready';
                statusEl.style.color = '';
            }
            
        }, function(error) {
            clearTimeout(connectTimeout);
            console.error('❌ WebSocket connection failed');
            console.error('Error object:', error);
            
            if (statusEl) {
                statusEl.innerHTML = '<span class="status-indicator" style="background: #f59e0b;"></span>WebSocket failed • Using REST API';
                statusEl.style.color = '#f59e0b';
            }
            
            console.log('📡 Falling back to REST API for transcription...');
            websocket = { useRest: true };
        });
        
    } catch (error) {
        console.error('❌ Error setting up WebSocket:', error);
        connectNativeWebSocket();
    }
}

function connectNativeWebSocket() {
    console.warn('⚠️ WebSocket connection failed. Using REST API fallback for transcription.');
    
    if (statusEl) {
        statusEl.innerHTML = '<span class="status-indicator" style="background: #f59e0b;"></span>Using REST API • Transcription active';
        statusEl.style.color = '#f59e0b';
    }
    
    websocket = { useRest: true };
    console.log('✅ REST API fallback enabled');
}

function setupAudioStreaming() {
    if (!audioContext || !mediaStream) {
        console.error('Audio context or stream not available');
        return;
    }
    
    try {
        setupMediaRecorderStreaming();
    } catch (error) {
        console.error('MediaRecorder setup failed, trying ScriptProcessor:', error);
        setupScriptProcessorStreaming();
    }
}

function setupScriptProcessorStreaming() {
    try {
        const bufferSize = 4096;
        processorNode = audioContext.createScriptProcessor(bufferSize, 1, 1);
        
        let sequenceNumber = 0;
        
        processorNode.onaudioprocess = function(event) {
            if (!isMicActive || !websocket) return;
            
            const inputBuffer = event.inputBuffer;
            const inputData = inputBuffer.getChannelData(0);
            
            const pcmData = new Int16Array(inputData.length);
            for (let i = 0; i < inputData.length; i++) {
                const s = Math.max(-1, Math.min(1, inputData[i]));
                pcmData[i] = s < 0 ? s * 0x8000 : s * 0x7FFF;
            }
            
            const byteArray = new Uint8Array(pcmData.buffer);
            const dataArray = Array.from(byteArray);
            
            const audioChunk = {
                data: dataArray,
                sessionId: sessionId,
                timestamp: Date.now(),
                sequenceNumber: sequenceNumber++,
                isLastChunk: false
            };
            
            sendAudioChunk(audioChunk);
        };
        
        const source = audioContext.createMediaStreamSource(mediaStream);
        source.connect(processorNode);
        processorNode.connect(audioContext.destination);
        
        console.log('ScriptProcessor audio streaming setup complete');
        
    } catch (error) {
        console.error('Error setting up ScriptProcessor:', error);
    }
}

function setupMediaRecorderStreaming() {
    try {
        const mimeTypes = [
            'audio/webm;codecs=opus',
            'audio/webm',
            'audio/ogg;codecs=opus',
            'audio/mp4'
        ];
        
        let selectedMimeType = null;
        for (const mimeType of mimeTypes) {
            if (MediaRecorder.isTypeSupported(mimeType)) {
                selectedMimeType = mimeType;
                break;
            }
        }
        
        if (!selectedMimeType) {
            console.warn('No supported audio MIME type found, using default');
            selectedMimeType = '';
        }
        
        console.log('Using MIME type:', selectedMimeType);
        
        const mediaRecorder = new MediaRecorder(mediaStream, {
            mimeType: selectedMimeType
        });
        
        let sequenceNumber = 0;
        
        mediaRecorder.ondataavailable = function(event) {
            if (!isMicActive || !websocket) {
                return;
            }
            
            if (event.data && event.data.size > 0) {
                const reader = new FileReader();
                reader.onloadend = function() {
                    try {
                        const arrayBuffer = reader.result;
                        if (!arrayBuffer || arrayBuffer.byteLength === 0) {
                            console.warn('Empty array buffer received');
                            return;
                        }
                        
                        const byteArray = new Uint8Array(arrayBuffer);
                        const dataArray = Array.from(byteArray);
                        
                        if (dataArray.length > 0) {
                            const audioChunk = {
                                data: dataArray,
                                sessionId: sessionId,
                                timestamp: Date.now(),
                                sequenceNumber: sequenceNumber++,
                                isLastChunk: false
                            };
                            
                            console.log(`✅ Sending audio chunk ${sequenceNumber - 1}, size: ${dataArray.length} bytes`);
                            sendAudioChunk(audioChunk);
                        } else {
                            console.warn('⚠️ Skipping empty audio chunk');
                        }
                    } catch (error) {
                        console.error('❌ Error processing audio data:', error);
                    }
                };
                reader.onerror = function(error) {
                    console.error('❌ FileReader error:', error);
                };
                reader.readAsArrayBuffer(event.data);
            } else {
                console.warn('⚠️ Received empty data chunk, size:', event.data ? event.data.size : 0);
            }
        };
        
        mediaRecorder.onerror = function(event) {
            console.error('❌ MediaRecorder error:', event.error);
        };
        
        mediaRecorder.onstart = function() {
            console.log('✅ MediaRecorder started successfully');
        };
        
        mediaRecorder.onstop = function() {
            console.log('MediaRecorder stopped');
        };
        
        try {
            mediaRecorder.start(7000);
            console.log('MediaRecorder started with 7s timeslice');
        } catch (error) {
            console.error('❌ Error starting MediaRecorder:', error);
            throw error;
        }
        
        processorNode = { mediaRecorder };
        console.log('MediaRecorder audio streaming setup complete');
        
    } catch (error) {
        console.error('MediaRecorder setup failed:', error);
        throw error;
    }
}

let lastStompSentTime = 0;
const STOMP_MIN_INTERVAL = 7000;

function sendAudioChunk(chunk) {
    if (!websocket) {
        console.warn('WebSocket not connected, cannot send audio chunk');
        return;
    }
    
    const now = Date.now();
    
    try {
        if (websocket.useRest) {
            sendAudioChunkViaRest(chunk);
        } else if (websocket.stompClient && websocket.stompClient.connected) {
            if (now - lastStompSentTime < STOMP_MIN_INTERVAL) {
                console.debug('⏳ Throttling STOMP request to avoid quota limits');
                return;
            }
            lastStompSentTime = now;
            
            websocket.stompClient.send('/app/audio/stream', {}, JSON.stringify(chunk));
            console.debug('✅ Sent audio chunk via STOMP:', chunk.sequenceNumber);
        } else if (websocket.send && websocket.readyState === WebSocket.OPEN) {
            websocket.send(JSON.stringify(chunk));
            console.debug('✅ Sent audio chunk via native WebSocket:', chunk.sequenceNumber);
        } else {
            console.warn('⚠️ WebSocket not ready, chunk not sent. Connection state:', websocket);
        }
    } catch (error) {
        console.error('❌ Error sending audio chunk:', error);
    }
}

let restChunkCounter = 0;
let lastChunkSentTime = 0;
const MIN_CHUNK_INTERVAL = 7000;

function sendAudioChunkViaRest(chunk) {
    restChunkCounter++;
    const now = Date.now();
    
    if (now - lastChunkSentTime < MIN_CHUNK_INTERVAL) {
        console.debug('⏳ Throttling REST request to avoid quota limits');
        return;
    }
    lastChunkSentTime = now;
    
    fetch(`${BACKEND_URL}/api/audio/chunk`, {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
        },
        body: JSON.stringify(chunk)
    })
    .then(response => {
        if (!response.ok) {
            throw new Error(`HTTP error! status: ${response.status}`);
        }
        return response.json();
    })
    .then(data => {
        console.log('📝 REST transcription response:', data);
        if (data && data.text) {
            handleTranscriptionResponse(data);
        }
    })
    .catch(error => {
        console.error('❌ Error sending chunk via REST:', error);
    });
}

function handleTranscriptionResponse(response) {
    console.log('Received transcription response:', response);
    
    if (!transcriptionOutput) {
        console.warn('Transcription output element not found');
        return;
    }
    
    if (!response) {
        console.warn('Empty response received');
        return;
    }
    
    try {
        if (response.text && response.text.startsWith('Error:')) {
            transcriptionOutput.textContent = response.text;
            transcriptionOutput.style.color = '#f56565';
            console.error('Transcription error:', response.text);
        } else if (response.isComplete) {
            if (response.text && response.text.trim()) {
                transcriptionOutput.textContent = response.text;
            }
            transcriptionOutput.style.color = '';
            console.log('Final transcription received');
        } else if (response.isPartial) {
            if (response.text && response.text.trim()) {
                const currentText = transcriptionOutput.textContent || '';
                if (!currentText.endsWith(response.text)) {
                    transcriptionOutput.textContent = currentText + response.text;
                    transcriptionOutput.scrollTop = transcriptionOutput.scrollHeight;
                }
                console.log('✅ Partial transcription:', response.text);
            } else {
                if (!transcriptionOutput.textContent || transcriptionOutput.textContent === 'Listening...') {
                    transcriptionOutput.textContent = 'Listening...';
                    transcriptionOutput.style.color = '#8b9cff';
                    transcriptionOutput.style.fontStyle = 'italic';
                }
                console.log('⏳ Empty partial response - waiting for transcription...');
            }
        } else if (response.text && response.text.trim()) {
            transcriptionOutput.textContent = (transcriptionOutput.textContent || '') + response.text;
            transcriptionOutput.style.color = '';
            transcriptionOutput.style.fontStyle = 'normal';
            transcriptionOutput.scrollTop = transcriptionOutput.scrollHeight;
        } else if (!transcriptionOutput.textContent) {
            transcriptionOutput.textContent = 'Listening...';
            transcriptionOutput.style.color = '#8b9cff';
            transcriptionOutput.style.fontStyle = 'italic';
        }
    } catch (error) {
        console.error('Error handling transcription response:', error);
    }
}

window.addEventListener('pagehide', function() {
    if (isMicActive) {
        stopAudio();
    }
});

document.addEventListener('visibilitychange', function() {
    if (document.hidden && isMicActive) {
    }
});
