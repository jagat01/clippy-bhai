# Clippy Bhai 💧

Ultra-lightweight Windows desktop companion (Java 21 · Spring Boot 3.5 · JavaFX 21).
Every 30 minutes a 3D-shaded "Bhai" walks onto your screen above the taskbar, delivers a
cloud-generated Hinglish water reminder (Gemma 3 27B on Google AI Studio), and says it aloud
(ElevenLabs `eleven_multilingual_v2`, or Windows SpeechSynthesizer as a fallback).

## Structure

```
src/main/java/com/jagat/clippy
├── ClippyApplication.java                 # boots JavaFX toolkit + Spring (no web server)
├── config/
│   ├── CompanionProperties.java           # companion.* config record
│   └── HttpClientConfig.java              # RestClient on JDK HttpClient + virtual threads
├── dialogue/
│   ├── GeminiApi.java                     # generateContent request/response records
│   └── CloudBhaiDialogueService.java      # Gemma 3 27B Hinglish line + offline fallback
├── voice/
│   └── CloudVoiceService.java             # ElevenLabs -> temp .mp3 -> MediaPlayer; PowerShell fallback
├── companion/
│   ├── CompanionStageManager.java         # transparent always-on-top overlay & choreography
│   └── character/
│       ├── CompanionCharacter.java
│       ├── GifCompanionCharacter.java     # loads /salman_3d_walk.gif if present
│       └── ProceduralBhaiCharacter.java   # asset-free gradient-shaded animated fallback
└── scheduler/
    └── HydrationScheduler.java            # @Scheduled every 30 min + system tray menu
src/main/resources/application.properties
```

## Configure

Copy `application.properties.example` to `application.properties` in the project root (it is gitignored) and set your keys, or set the `GEMINI_API_KEY` / `ELEVENLABS_API_KEY` environment variables:

```properties
companion.gemini.api-key=YOUR_GEMINI_API_KEY
companion.elevenlabs.api-key=YOUR_ELEVENLABS_API_KEY
companion.elevenlabs.voice-id=F8IvasoAdpDhOjLm5YBm
```

The app also reads from an external `application.properties` placed in the project root directory, so you can edit keys at any time without rebuilding.

Optional: drop a transparent animated `salman_3d_walk.gif` (walking left) into
`src/main/resources/` to replace the procedural character.

## Run

```powershell
mvn spring-boot:run
# or
mvn package
java -Xms32m -Xmx192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 "-Djava.awt.headless=false" -jar target\clippy-bhai-1.0.0.jar
```

Use the tray icon (water drop) for **Trigger Bhai Now**, **Snooze 1 Hour**, and **Exit**.
Double-clicking the tray icon also triggers Bhai.
