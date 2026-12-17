package com.jagat.clippy.voice;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.jagat.clippy.config.CompanionProperties;
import javafx.application.Platform;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Speaks dialogue using ElevenLabs cloud TTS, played through JavaFX {@link MediaPlayer}.
 * Falls back to Windows' built-in {@code System.Speech.Synthesis.SpeechSynthesizer} via PowerShell
 * when no ElevenLabs key is configured or the cloud call fails.
 */
@Slf4j
@Service
public class CloudVoiceService implements DisposableBean {

    private static final MediaType AUDIO_MPEG = MediaType.valueOf("audio/mpeg");
    private static final boolean IS_WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    private final RestClient elevenLabsRestClient;
    private final CompanionProperties properties;
    private final ExecutorService voiceExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, Path> prefetchedAudio = new ConcurrentHashMap<>();

    /** Strong reference: prevents the player from being garbage-collected mid-playback. Accessed on the FX thread. */
    private MediaPlayer mediaPlayer;
    private Path currentAudioFile;
    private volatile Process speechProcess;

    public CloudVoiceService(@Qualifier("elevenLabsRestClient") RestClient elevenLabsRestClient,
                             CompanionProperties properties) {
        this.elevenLabsRestClient = elevenLabsRestClient;
        this.properties = properties;
    }

    public boolean isCloudVoiceEnabled() {
        return properties.elevenlabs().enabled();
    }

    /**
     * Synthesises audio ahead of time (blocking; call from a virtual thread) so playback can start
     * immediately when the character finishes walking in. Failures are non-fatal.
     */
    public void prefetch(String text) {
        if (!isCloudVoiceEnabled() || text == null || text.isBlank() || prefetchedAudio.containsKey(text)) {
            return;
        }
        try {
            prefetchedAudio.put(text, synthesize(text));
        } catch (Exception e) {
            log.warn("Voice prefetch failed ({}) - will retry at playback time", e.getMessage());
        }
    }

    /** Speaks asynchronously. {@code onFinished} runs (on any thread) once speech ends or fails. */
    public void speak(String text, Runnable onFinished) {
        Runnable done = once(onFinished);
        voiceExecutor.submit(() -> {
            try {
                speakBlocking(text, done);
            } catch (Exception e) {
                log.warn("Speech failed: {}", e.getMessage());
                done.run();
            }
        });
    }

    /** Stops any ongoing playback (cloud audio or PowerShell speech). */
    public void stop() {
        Process process = speechProcess;
        if (process != null && process.isAlive()) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
        if (Platform.isFxApplicationThread()) {
            disposePlayer();
        } else {
            Platform.runLater(this::disposePlayer);
        }
    }

    // ------------------------------------------------------------------ internals

    private void speakBlocking(String text, Runnable done) {
        if (!isCloudVoiceEnabled()) {
            log.info("ELEVENLABS_API_KEY not set - using Windows SpeechSynthesizer");
            speakWithWindowsSpeech(text, done);
            return;
        }
        try {
            Path audio = prefetchedAudio.remove(text);
            if (audio == null || !Files.exists(audio)) {
                audio = synthesize(text);
            }
            play(audio, text, done);
        } catch (Exception e) {
            log.warn("ElevenLabs TTS failed ({}) - falling back to Windows speech", e.getMessage());
            speakWithWindowsSpeech(text, done);
        }
    }

    private static final String DEFAULT_FREE_VOICE = "pNInz6obpgDQGcFmaJgB";

    private Path synthesize(String text) throws IOException {
        var eleven = properties.elevenlabs();
        String primaryVoice = eleven.voiceId();
        try {
            return callElevenLabsTts(text, primaryVoice);
        } catch (org.springframework.web.client.RestClientResponseException e) {
            if (e.getStatusCode().value() == 402 && !DEFAULT_FREE_VOICE.equals(primaryVoice)) {
                log.warn("Configured voice [{}] requires a paid plan (402) - falling back to default free voice (Adam)", primaryVoice);
                return callElevenLabsTts(text, DEFAULT_FREE_VOICE);
            }
            throw e;
        }
    }

    private Path callElevenLabsTts(String text, String voiceId) throws IOException {
        var eleven = properties.elevenlabs();
        long start = System.nanoTime();

        byte[] audio = elevenLabsRestClient.post()
                .uri("/v1/text-to-speech/{voiceId}?output_format=mp3_44100_128", voiceId)
                .header("xi-api-key", eleven.apiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .accept(AUDIO_MPEG)
                .body(new TextToSpeechRequest(text, eleven.modelId(), new VoiceSettings(0.45, 0.80, 0.35, true)))
                .retrieve()
                .body(byte[].class);

        if (audio == null || audio.length == 0) {
            throw new IOException("ElevenLabs returned an empty audio payload");
        }
        Path file = Files.createTempFile("bhai-voice-", ".mp3");
        Files.write(file, audio);
        file.toFile().deleteOnExit();
        log.info("ElevenLabs audio ready (voice={}): {} KB in {} ms", voiceId, audio.length / 1024, (System.nanoTime() - start) / 1_000_000);
        return file;
    }

    private void play(Path audioFile, String text, Runnable done) {
        Platform.runLater(() -> {
            disposePlayer();
            try {
                MediaPlayer player = new MediaPlayer(new Media(audioFile.toUri().toString()));
                mediaPlayer = player;
                currentAudioFile = audioFile;
                player.setOnEndOfMedia(() -> {
                    if (mediaPlayer == player) {
                        disposePlayer();
                    }
                    done.run();
                });
                player.setOnError(() -> {
                    log.warn("MediaPlayer error: {} - falling back to Windows speech", player.getError());
                    if (mediaPlayer == player) {
                        disposePlayer();
                    }
                    voiceExecutor.submit(() -> speakWithWindowsSpeech(text, done));
                });
                player.play();
            } catch (RuntimeException e) {
                log.warn("Unable to play audio ({}) - falling back to Windows speech", e.getMessage());
                deleteQuietly(audioFile);
                voiceExecutor.submit(() -> speakWithWindowsSpeech(text, done));
            }
        });
    }

    /** Must run on the FX thread. */
    private void disposePlayer() {
        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.dispose();
            mediaPlayer = null;
        }
        if (currentAudioFile != null) {
            deleteQuietly(currentAudioFile);
            currentAudioFile = null;
        }
    }

    private void speakWithWindowsSpeech(String text, Runnable done) {
        if (!IS_WINDOWS) {
            log.warn("Windows speech fallback unavailable on this OS");
            done.run();
            return;
        }
        String script = """
                Add-Type -AssemblyName System.Speech;
                $s = New-Object System.Speech.Synthesis.SpeechSynthesizer;
                $s.Rate = 0; $s.Volume = 100;
                $s.Speak('%s');
                $s.Dispose();
                """.formatted(text.replace("'", "''"));
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));

        try {
            Process process = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
                    "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-EncodedCommand", encoded)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            speechProcess = process;
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (IOException e) {
            log.warn("PowerShell speech failed: {}", e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            speechProcess = null;
            done.run();
        }
    }

    private static Runnable once(Runnable delegate) {
        AtomicBoolean fired = new AtomicBoolean();
        return () -> {
            if (delegate != null && fired.compareAndSet(false, true)) {
                delegate.run();
            }
        };
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // File may still be locked by the media pipeline on Windows; deleteOnExit is the safety net.
        }
    }

    @Override
    public void destroy() {
        stop();
        voiceExecutor.shutdownNow();
        prefetchedAudio.values().forEach(CloudVoiceService::deleteQuietly);
        prefetchedAudio.clear();
    }

    // ------------------------------------------------------------------ ElevenLabs JSON

    record TextToSpeechRequest(
            String text,
            @JsonProperty("model_id") String modelId,
            @JsonProperty("voice_settings") VoiceSettings voiceSettings) {
    }

    record VoiceSettings(
            double stability,
            @JsonProperty("similarity_boost") double similarityBoost,
            double style,
            @JsonProperty("use_speaker_boost") boolean useSpeakerBoost) {
    }
}
