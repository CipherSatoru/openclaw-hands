# OpenClaw Hands

> Giving your AI agent eyes, ears, hands, feet, and a mouth on Android

OpenClaw Hands is an Android companion app for [OpenClaw](https://github.com/openclaw) that bridges the gap between your AI agent running in Termux and your phone's native capabilities. It provides a local HTTP/WebSocket API that allows your AI to **see** your screen, **hear** through your microphone, **control** your device, **navigate** apps, and **speak** aloud.

## Features

| Sense | Capability | API Endpoint |
|-------|-----------|--------------|
| 👀 **Eyes** | Live screen streaming (WebSocket MJPEG) | `WS /ws/screen` |
| 👀 **Eyes** | Single screenshot | `GET /screenshot` |
| 👀 **Eyes** | Read screen text (Accessibility) | `GET /text` |
| 👀 **Eyes** | Full UI element tree | `GET /ui-tree` |
| 👂 **Ears** | Microphone streaming (WebSocket PCM) | `WS /ws/mic` |
| 👆 **Hands** | Tap at coordinates | `POST /tap` |
| 👆 **Hands** | Swipe gestures | `POST /swipe` |
| 👆 **Hands** | Type text | `POST /type` |
| 👆 **Hands** | Click by text label | `POST /click-text` |
| 🦶 **Feet** | Back / Home / Recents | `POST /back` `POST /home` `POST /recents` |
| 🦶 **Feet** | Scroll up/down | `POST /scroll` |
| 🦶 **Feet** | Open any app | `POST /open-app` |
| 🦶 **Feet** | List installed apps | `GET /apps` |
| 🗣️ **Mouth** | Text-to-speech (Google Neural TTS) | `POST /speak` |
| 🖥️ **Web UI** | Browser control panel | `GET /` |

## How It Works

```
┌─────────────┐     HTTP/WS      ┌──────────────────┐
│  OpenClaw   │ ◄──────────────► │  OpenClaw Hands  │
│  (Termux)   │  localhost:19876 │  (Android App)   │
│             │                  │                  │
│  AI Agent   │                  │  MediaProjection │
│  Tools      │                  │  Accessibility   │
│  Scripts    │                  │  TextToSpeech    │
└─────────────┘                  └──────────────────┘
```

The app runs a lightweight HTTP + WebSocket server on your phone (port 19876). Termux connects to it locally, giving the OpenClaw AI full control of your device.

## Requirements

- Android 7.0+ (API 24)
- [Termux](https://f-droid.org/packages/com.termux/)
- [OpenClaw](https://github.com/openclaw) (optional, but recommended)

## Installation

1. Download the latest APK from [Releases](../../releases)
2. Install it on your Android device
3. Open the app and tap **Start Server**
4. Go to **Settings → Accessibility** and enable **OpenClaw Hands**
5. Tap **Start Screen Stream** to enable screen capture

## Quick Start from Termux

```bash
# Install the phone bridge
curl -sL https://raw.githubusercontent.com/CipherSatoru/openclaw-hands/main/scripts/phone.sh -o ~/.openclaw/scripts/phone.sh
chmod +x ~/.openclaw/scripts/phone.sh

# Test connection
phone status

# Take a screenshot
phone screenshot

# Make the phone speak
phone speak "Hello from OpenClaw!"

# List all apps
phone apps

# Open Chrome
phone open com.android.chrome

# Read what's on screen
phone text

# Tap at coordinates
phone tap 540 1200

# Swipe to scroll
phone swipe 540 1500 540 500
```

## API Reference

### Status
```
GET /status
Response: {"running":true,"ip":"192.168.1.47","port":19876,"streaming":true,"tts":true}
```

### Screen
```
GET /screenshot              → Returns JPEG image
WS  /ws/screen               → WebSocket MJPEG stream (~15fps)
GET /text                    → Returns {"text":"...screen text..."}
GET /ui-tree                 → Returns full UI accessibility tree
```

### Touch & Gesture
```
POST /tap     Body: "x,y"                          → Tap at coordinates
POST /swipe   Body: "x1,y1,x2,y2,duration"         → Swipe gesture
POST /scroll  Body: "x,y1,y2,duration"             → Scroll gesture
POST /type    Body: "text to type"                  → Type text
POST /click-text Body: "Button Label"               → Click element by text
```

### Navigation
```
POST /back       → Press Back button
POST /home       → Press Home button
POST /recents    → Show recent apps
POST /notifications → Pull down notification shade
```

### Apps
```
GET  /apps                    → List installed apps as JSON array
POST /open-app Body: "package.name"  → Launch app
POST /shell    Body: "command"       → Run shell command
```

### Speech
```
POST /speak       Body: "Hello world"  → Speak text (async)
POST /speak-sync  Body: "Hello world"  → Speak text (wait for completion)
POST /tts-language Body: "en-US"       → Change TTS language
POST /tts-rate    Body: "1.2"          → Set speech rate
POST /tts-stop                         → Stop speaking
```

### Microphone
```
WS /ws/mic  → WebSocket PCM audio stream (16kHz mono)
```

### Web Control Panel
```
GET / → Full browser-based control panel with:
  - Live screen view (tap to click, drag to swipe)
  - Navigation buttons (Home, Back, Recents, Notifications)
  - Type and Speak input fields
  - App launcher
  - Activity log
```

## Building from Source

### Prerequisites
- JDK 17+
- Android SDK (API 30+)
- Build tools 30+

```bash
git clone https://github.com/CipherSatoru/openclaw-hands.git
cd openclaw-hands
chmod +x build.sh
./build.sh
```

The APK will be at `./openclaw-hands.apk`

## Architecture

```
openclaw-hands/
├── AndroidManifest.xml
├── build.sh                      # Manual build script
├── src/main/java/com/openclaw/hands/
│   ├── MainActivity.java          # UI & permission management
│   ├── ControlService.java        # HTTP/WebSocket server (foreground service)
│   ├── ScreenCapture.java         # MediaProjection screen streaming
│   ├── ScreenStreamService.java   # Foreground service for screen capture
│   ├── OpenClawAccessibilityService.java  # Touch/type/navigation control
│   ├── TTSEngine.java             # Google Neural TTS integration
│   ├── MicStreamer.java            # Microphone WebSocket streaming
│   └── WebPanel.java              # Browser-based control panel
├── src/main/res/
│   ├── layout/activity_main.xml
│   ├── values/strings.xml
│   ├── values/styles.xml
│   ├── xml/accessibility_config.xml
│   └── drawable/ic_launcher.xml
└── scripts/
    └── phone.sh                   # Termux bridge script
```

## Security

- All communication is **localhost only** (no external network access)
- No data is sent to external servers
- Screen capture requires explicit user permission each session
- Accessibility service requires manual user enable in system settings
- No root required

## License

MIT License - see [LICENSE](LICENSE) for details.

## Contributing

Pull requests welcome! Please open an issue first to discuss major changes.

## Author

**Moses Kamau** ([@CipherSatoru](https://github.com/CipherSatoru))
- Instagram: [@krom_yuta](https://instagram.com/krom_yuta)

## Acknowledgments

Built for the [OpenClaw](https://github.com/openclaw) AI agent platform.

---
If you find this useful, give it a star and follow me on [Instagram](https://instagram.com/krom_yuta)!
