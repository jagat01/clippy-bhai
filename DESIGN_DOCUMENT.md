# Clippy Bhai — System Architecture & Design Document

> **A Cloud-Powered, Ultra-Lightweight Windows Desktop Companion**  
> *Built with Java 21 (LTS), Spring Boot 3.5+, and JavaFX 21*

---

## 1. Executive Summary

**Clippy Bhai** is an ultra-lightweight desktop companion application engineered specifically for low-resource Windows workstations (8 GB RAM targets). It periodically surfaces an animated avatar of Bollywood star Salman Khan above the Windows taskbar, delivers a witty, AI-generated Hinglish hydration reminder, speaks the dialogue aloud via cloud text-to-speech, and retreats off-screen upon user acknowledgement.

Unlike traditional desktop utilities that consume hundreds of megabytes of RAM running embedded Chromium engines (Electron) or heavy local LLMs, Clippy Bhai offloads 100% of reasoning and audio synthesis to Cloud APIs. The local runtime couples **Spring Boot 3.5** (headless core) with **JavaFX 21** (rendering & media engine), executing under a **sub-192 MB heap ceiling** and consuming virtually **0% CPU** between reminder cycles.

---

## 2. Key Architectural Goals & Constraints

| Goal / Constraint | Design Choice | Impact / Benefit |
| :--- | :--- | :--- |
| **Ultra-Low Memory Footprint** | No embedded web container (`web-application-type=none`), Serial GC, Tier 1 C1 JIT compiler, and max heap clamped to 192 MB. | Idle working set runs between **140 MB – 180 MB RAM**. |
| **Zero UI Freezes** | All network requests and pre-fetching operate on **Java 21 Virtual Threads** (`newVirtualThreadPerTaskExecutor`). | JavaFX Application Thread maintains a locked 60 FPS during window animations. |
| **Zero-Window Artifacts** | `StageStyle.TRANSPARENT` with an invisible 1-pixel `StageStyle.UTILITY` owner stage. | Window does not appear in Windows Alt+Tab or taskbar; renders cleanly above taskbar on any monitor. |
| **Resilient Cloud Operations** | Multi-tier fallback hierarchy across both LLM and TTS pipelines. | App never crashes or goes mute: degrades gracefully from primary model/voice to backup models/voices and OS speech synthesizer. |

---

## 3. High-Level Architecture Diagram

```mermaid
flowchart TD
    subgraph "Windows Desktop Environment"
        ST["Windows System Tray<br/>(AWT EventQueue)"]
        UI["Transparent Overlay Window<br/>(JavaFX Application Thread)"]
    end

    subgraph "Spring Boot Core (Background)"
        APP["ClippyApplication<br/>(Lifecycle & Boot Orchestrator)"]
        SCHED["HydrationScheduler<br/>(@Scheduled every 30 mins)"]
        CONFIG["CompanionProperties<br/>(application.properties)"]
    end

    subgraph "Asynchronous Services (Virtual Threads)"
        LLM_SVC["CloudBhaiDialogueService<br/>(RestClient on Virtual Threads)"]
        TTS_SVC["CloudVoiceService<br/>(RestClient on Virtual Threads)"]
    end

    subgraph "External Cloud APIs & OS Fallbacks"
        GEMINI["Google Gemini / Gemma API<br/>(gemini-3.5-flash-lite / gemma-4)"]
        ELEVEN["ElevenLabs Multilingual V2<br/>(Custom Voice / Adam Voice)"]
        WIN_TTS["Windows PowerShell<br/>(System.Speech.Synthesis)"]
    end

    APP --> SCHED
    CONFIG --> LLM_SVC
    CONFIG --> TTS_SVC

    SCHED -- "1. Trigger Reminder" --> LLM_SVC
    LLM_SVC -- "2. Fetch Dialogue" --> GEMINI
    LLM_SVC -- "3. Return Clean Hinglish" --> SCHED

    SCHED -- "4. Prefetch Audio" --> TTS_SVC
    TTS_SVC -- "5. Synthesize MP3" --> ELEVEN
    TTS_SVC -. "Fallback (if 401/offline)" .-> WIN_TTS

    SCHED -- "6. Show Window (Platform.runLater)" --> UI
    UI -- "7. Play Audio" --> TTS_SVC
    ST -- "Manual Trigger / Snooze / Exit" --> SCHED
```

---

## 4. Component Deep Dive

### 4.1 Application Lifecycle & The JavaFX-Spring Bridge
* **Source:** [`ClippyApplication.java`](file:///c:/Users/jagat/java-project/Clippy/src/main/java/com/jagat/clippy/ClippyApplication.java)

Standard JavaFX applications require launching via `Application.launch()`, which halts the calling thread and assumes full control of the main method. To integrate cleanly with Spring Boot in a standalone executable JAR:

1. **Decoupled FX Initialization:** The JavaFX platform is booted explicitly via `Platform.startup(() -> {})` before Spring initializes.
2. **Prevent Premature Exit:** `Platform.setImplicitExit(false)` prevents JavaFX from shutting down when the companion overlay is closed/hidden.
3. **Dual-GUI Headless Mode:** System property `java.awt.headless=false` is enforced so that AWT `SystemTray` and JavaFX can co-exist within the same JVM process.

---

### 4.2 Cloud LLM Dialogue Generation
* **Source:** [`CloudBhaiDialogueService.java`](file:///c:/Users/jagat/java-project/Clippy/src/main/java/com/jagat/clippy/dialogue/CloudBhaiDialogueService.java)
* **Contract Models:** [`GeminiApi.java`](file:///c:/Users/jagat/java-project/Clippy/src/main/java/com/jagat/clippy/dialogue/GeminiApi.java)

Dialogue generation acts as an autonomous personality engine:
* **Persona & Context Injection:** Constructs dynamic situational prompts (debugging prod bugs, surviving Friday deployments, endless code reviews) directing the model to speak in Salman Khan’s signature swag.
* **Header-Based Authentication:** Employs the `x-goog-api-key` header to prevent credentials from appearing in URL logs.
* **Model Failover Chain:** Iterates through `companion.gemini.model-chain` (`gemini-3.5-flash-lite`, `gemma-4-31b-it`). If Google returns an HTTP 500 or timeout, the next candidate is evaluated immediately.
* **Sanitization Filter:** Strips speaker prefixes (`Bhai: `, `Salman: `), markdown artifacts (`*`, `#`, quotes), thought chains (`thought: true`), and restricts length to a punchy **14 words maximum**.
* **Static Fallback:** In total network disconnection, defaults to: `"Dude, pehle paani pi le! It's done bro."`

---

### 4.3 Cloud Voice Service & Multi-Tier Fallback
* **Source:** [`CloudVoiceService.java`](file:///c:/Users/jagat/java-project/Clippy/src/main/java/com/jagat/clippy/voice/CloudVoiceService.java)

```mermaid
flowchart TD
    START(["Voice Request (Text)"]) --> CHECK_KEY{"Is API Key Configured?"}
    
    CHECK_KEY -- No --> WIN_SPEECH["Execute PowerShell<br/>System.Speech.Synthesis"]
    CHECK_KEY -- Yes --> CALL_PRIMARY["Call ElevenLabs API<br/>(Configured Voice ID)"]
    
    CALL_PRIMARY --> RESP_PRIMARY{"HTTP Status?"}
    
    RESP_PRIMARY -- "200 OK" --> PLAY_AUDIO["Write Temp .mp3 &<br/>Play via JavaFX MediaPlayer"]
    RESP_PRIMARY -- "402 Payment Required<br/>(Library Voice Restricted)" --> CALL_DEFAULT["Call ElevenLabs API<br/>(Default Free 'Adam' Voice)"]
    RESP_PRIMARY -- "401 / 5xx / Network Error" --> WIN_SPEECH
    
    CALL_DEFAULT --> RESP_DEFAULT{"HTTP Status?"}
    RESP_DEFAULT -- "200 OK" --> PLAY_AUDIO
    RESP_DEFAULT -- "Error" --> WIN_SPEECH

    PLAY_AUDIO --> CLEANUP["Dispose Player & Delete Temp File"]
    WIN_SPEECH --> DONE(["Finished"])
    CLEANUP --> DONE
```

* **Audio Playback Engine:** Synthesizes `audio/mpeg` via ElevenLabs `eleven_multilingual_v2`, writes to an OS-managed temporary file, and plays via `javafx.scene.media.MediaPlayer`.
* **Garbage Collection Defense:** Holds a strong instance reference to `mediaPlayer` to avoid JVM garbage collection terminating audio playback mid-sentence.
* **Free-Tier Protection (402 Fallback):** ElevenLabs restricts community-cloned voices on free tiers. The service catches HTTP 402 and automatically retries using the free pre-made voice (`pNInz6obpgDQGcFmaJgB` - Adam).
* **PowerShell Native Fallback:** If offline or unauthorized (HTTP 401), the service executes an encoded PowerShell script targeting `System.Speech.Synthesis.SpeechSynthesizer`.

---

### 4.4 Desktop Companion UI & Stage Manager
* **Source:** [`CompanionStageManager.java`](file:///c:/Users/jagat/java-project/Clippy/src/main/java/com/jagat/clippy/companion/CompanionStageManager.java)

The visual overlay handles transparent rendering and animations:
* **Taskbar & Alt-Tab Concealment:** An invisible 1-pixel `StageStyle.UTILITY` window serves as the owner of the transparent companion stage. Under Windows OS semantics, owned windows do not spawn separate taskbar buttons or Alt+Tab thumbnails.
* **Multi-Monitor Mouse Tracking:** Leverages `javafx.scene.robot.Robot` to query current cursor coordinates and docks the window to the working area of whichever monitor the user is actively using.
* **Animated Walk-In:** `TranslateTransition` moves the main container from `X = 380` (off-screen right) to `X = 0` over 2.4 seconds.
* **Speech Bubble Entrance:** Upon arrival, a dark neon cyber-styled speech card pops in via a sequential overshoot scale transition (`1.06x -> 1.0x`) and fades in.
* **Animated Walk-Out:** When the user clicks *"Pi Liya Bhai! 👍"*, the speech bubble fades out, the Salman Khan GIF mirrors horizontally (`imageView.setScaleX(-1)`), and slides back off-screen over 1.8 seconds.

---

### 4.5 Scheduler & Windows System Tray
* **Source:** [`HydrationScheduler.java`](file:///c:/Users/jagat/java-project/Clippy/src/main/java/com/jagat/clippy/scheduler/HydrationScheduler.java)

* **Eager Instantiation:** Declared with `@Lazy(false)` to ensure Spring registers the `@Scheduled(initialDelay = 4000, fixedRate = 1800000)` runner despite global `lazy-initialization=true`.
* **Parallel Pre-fetching:** Initiates dialogue generation and voice synthesis concurrently on Virtual Threads before sliding Bhai into view, eliminating visible UI latency.
* **Procedural Tray Icon:** Generates a high-DPI glossy water-drop icon dynamically via Java 2D `Graphics2D` and `GradientPaint`, eliminating missing asset dependencies.

---

## 5. End-to-End Sequence Diagram

```mermaid
sequenceDiagram
    autonumber
    participant Sch as HydrationScheduler
    participant Llm as CloudBhaiDialogueService
    participant Gem as Google Gemini API
    participant Tts as CloudVoiceService
    participant Elv as ElevenLabs API
    participant UI as CompanionStageManager (JavaFX)
    participant Usr as User

    Note over Sch: 30-Minute Timer Fires (Virtual Thread)
    Sch->>Llm: generateDialogue()
    Llm->>Gem: POST /v1beta/models/...:generateContent
    Gem-->>Llm: "Abe Jagat, pehle ek glass paani pi le bro!"
    Llm-->>Sch: Cleaned Dialogue String

    Sch->>Tts: prefetch(dialogue)
    Tts->>Elv: POST /v1/text-to-speech/...
    Elv-->>Tts: audio/mpeg (69 KB)
    Tts-->>Tts: Cache to bhai-voice-*.mp3

    Sch->>UI: showCompanion(dialogue) [Platform.runLater]
    Note over UI: Locate Active Monitor via Cursor
    UI->>UI: container.setTranslateX(380) -> stage.show()
    UI->>UI: TranslateTransition: X 380 -> 0 (2.4s)
    
    Note over UI: Walk-In Finished
    UI->>UI: Reveal Speech Bubble (Pop & Fade)
    UI->>Tts: speak(dialogue)
    Tts->>UI: MediaPlayer.play(cachedMp3)
    
    Usr->>UI: Clicks "Pi Liya Bhai! 👍"
    UI->>Tts: stop()
    UI->>UI: Fade out speech bubble
    UI->>UI: imageView.setScaleX(-1) [Mirror to Right]
    UI->>UI: TranslateTransition: X 0 -> 380 (1.8s)
    Note over UI: stage.hide() (Sleeps until next trigger)
```

---

## 6. Low-Memory Profiling & Runtime Tuning

To ensure seamless execution on 8 GB workstations running resource-intensive IDEs or Docker containers, the runtime configuration applies specific JVM constraints:

```properties
# Recommended execution parameters (configured in run-clippy.bat)
-Xms32m -Xmx192m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Djava.awt.headless=false --enable-native-access=ALL-UNNAMED
```

1. **`-Xms32m -Xmx192m`**: Caps heap allocation to 192 MB.
2. **`-XX:+UseSerialGC`**: Bypasses the G1 garbage collector in favor of the lightweight Serial collector, saving tens of megabytes of thread and barrier metadata overhead.
3. **`-XX:TieredStopAtLevel=1`**: Stops HotSpot compilation at Tier 1 (C1 compiler without profiling). This reduces startup time by 60% and slashes code cache memory usage.
4. **`spring.main.web-application-type=none`**: Disables embedded Tomcat, avoiding servlet filters, thread pools, and web engine allocations.
5. **Observed Memory Usage:** Steady-state working set (RSS) hovers at **~140 MB – 186 MB**, with zero CPU usage during sleep intervals.

---

## 7. Configuration Reference

Configuration is managed via [`application.properties`](file:///c:/Users/jagat/java-project/Clippy/application.properties):

```properties
# Personality & Assets
companion.user-name=Jagat
companion.character-gif=/Surprise What Sticker by Salman Khan Films.gif

# Google Gemini Cloud LLM
companion.gemini.api-key=YOUR_GEMINI_KEY
companion.gemini.base-url=https://generativelanguage.googleapis.com
companion.gemini.model=gemini-3.5-flash-lite
companion.gemini.fallback-models=gemini-3.5-flash-lite,gemma-4-31b-it
companion.gemini.timeout=20s

# ElevenLabs Cloud Text-to-Speech
companion.elevenlabs.api-key=YOUR_ELEVENLABS_KEY
companion.elevenlabs.base-url=https://api.elevenlabs.io
companion.elevenlabs.voice-id=F8IvasoAdpDhOjLm5YBm
companion.elevenlabs.model-id=eleven_multilingual_v2
companion.elevenlabs.timeout=30s
```

---

## 8. Directory & File Manifest

```text
c:\Users\jagat\java-project\Clippy
├── application.properties                     # External configuration (editable without rebuild)
├── run-clippy.bat                             # One-click background launcher (javaw)
├── DESIGN_DOCUMENT.md                         # This architecture specification
├── README.md                                  # User guide and quickstart
├── pom.xml                                    # Maven configuration (Java 21, Spring Boot 3.5, JavaFX 21)
└── src
    └── main
        ├── java/com/jagat/clippy
        │   ├── ClippyApplication.java         # Hybrid JavaFX-Spring Boot bootstrapper
        │   ├── config
        │   │   ├── CompanionProperties.java   # Type-safe configuration records
        │   │   └── HttpClientConfig.java      # RestClient with virtual thread execution
        │   ├── dialogue
        │   │   ├── CloudBhaiDialogueService.java # Gemini LLM dialogue generation & sanitizer
        │   │   └── GeminiApi.java             # Java 21 record schema for Gemini JSON contracts
        │   ├── voice
        │   │   └── CloudVoiceService.java     # ElevenLabs TTS, MP3 playback & PowerShell speech
        │   ├── companion
        │   │   └── CompanionStageManager.java # Transparent JavaFX overlay & transition choreography
        │   └── scheduler
        │       └── HydrationScheduler.java    # 30-min background timer & AWT System Tray
        └── resources
            ├── application.properties         # Packaged default configuration
            └── Surprise What Sticker by Salman Khan Films.gif # Animated companion asset
```
