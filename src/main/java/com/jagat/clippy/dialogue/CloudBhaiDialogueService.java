package com.jagat.clippy.dialogue;

import com.jagat.clippy.config.CompanionProperties;
import com.jagat.clippy.dialogue.GeminiApi.GenerateContentRequest;
import com.jagat.clippy.dialogue.GeminiApi.GenerateContentResponse;
import com.jagat.clippy.dialogue.GeminiApi.GenerationConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Generates a short, funny Hinglish water reminder in Salman Khan's style using
 * Gemma 3 27B hosted on Google AI Studio.
 * <p>
 * Calls are blocking but are always issued from virtual threads (see {@code HydrationScheduler}),
 * so they never block the JavaFX or AWT event threads.
 */
@Slf4j
@Service
public class CloudBhaiDialogueService {

    public static final String FALLBACK_DIALOGUE = "Dude, pehle paani pi le! It's done bro.";

    private static final int MAX_WORDS = 28;

    private static final List<String> SITUATIONS = List.of(
            "debugging a production bug since morning",
            "stuck in a never-ending code review",
            "resolving a nasty merge conflict",
            "about to deploy on a Friday evening",
            "staring at a failing CI pipeline",
            "refactoring legacy Java code",
            "in back-to-back standup and sprint meetings",
            "writing unit tests at full speed",
            "tuning JVM garbage collection settings",
            "drinking his fourth coffee instead of water");

    private static final String PROMPT_TEMPLATE = """
            You are Bollywood superstar Salman Khan ("Bhai"), popping up on the desktop of %s, \
            a senior software developer who is currently %s.
            Write ONE complete, funny Hinglish sentence (Hindi in Roman script mixed with English) \
            reminding %s to drink water right now.
            Rules:
            - Keep it punchy (around 12 to 20 words, maximum %d words).
            - It MUST be a single, completely finished sentence ending with proper punctuation (. or !). Never cut off mid-thought.
            - Use Salman Khan's swag, confidence and signature dialogue style; light developer humour is welcome.
            - Keep the signature vibe of: "Dude, pehle paani pi le! It's done bro."
            - Output ONLY the sentence. No quotes, no asterisks, no emojis, no hashtags, no speaker label, no explanation.
            """;

    private final RestClient geminiRestClient;
    private final CompanionProperties properties;

    public CloudBhaiDialogueService(@Qualifier("geminiRestClient") RestClient geminiRestClient,
                                    CompanionProperties properties) {
        this.geminiRestClient = geminiRestClient;
        this.properties = properties;
    }

    /**
     * Blocking call that returns a fresh dialogue line, or {@link #FALLBACK_DIALOGUE} if the
     * API key is missing, the network is down, or the model returns nothing usable.
     */
    public String generateDialogue() {
        var gemini = properties.gemini();
        if (!gemini.enabled()) {
            log.warn("GEMINI_API_KEY not set - using offline fallback dialogue");
            return FALLBACK_DIALOGUE;
        }

        String user = properties.userName();
        String situation = SITUATIONS.get(ThreadLocalRandom.current().nextInt(SITUATIONS.size()));
        String prompt = PROMPT_TEMPLATE.formatted(user, situation, user, MAX_WORDS);
        var request = GenerateContentRequest.ofUserPrompt(prompt, new GenerationConfig(1.0, 0.95, 64, 300));

        for (String model : gemini.modelChain()) {
            long start = System.nanoTime();
            try {
                GenerateContentResponse response = geminiRestClient.post()
                        .uri("/v1beta/models/{model}:generateContent", model)
                        .header("x-goog-api-key", gemini.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(GenerateContentResponse.class);

                String dialogue = response == null ? null
                        : response.firstText().map(CloudBhaiDialogueService::sanitize).orElse(null);
                if (dialogue == null || dialogue.isBlank()) {
                    log.warn("{} returned no usable text (feedback={}) - trying next model",
                            model, response == null ? null : response.promptFeedback());
                    continue;
                }
                log.info("Bhai dialogue from {} in {} ms: {}", model, (System.nanoTime() - start) / 1_000_000, dialogue);
                return dialogue;
            } catch (RestClientException e) {
                log.warn("{} unavailable ({}) - trying next model", model, firstLine(e.getMessage()));
            }
        }
        log.warn("All cloud models failed - using fallback dialogue");
        return FALLBACK_DIALOGUE;
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "unknown error";
        }
        int newline = message.indexOf('\n');
        String line = newline < 0 ? message : message.substring(0, newline);
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }

    /** Normalises raw model output into a single clean sentence of at most {@value #MAX_WORDS} words. */
    static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String line = raw.lines()
                .map(String::strip)
                .filter(l -> !l.isEmpty())
                .findFirst()
                .orElse("");

        line = line.replaceAll("[*_`#\"“”]", "")
                .replaceFirst("(?i)^(salman( khan)?|bhai)\\s*:\\s*", "")
                .replaceAll("\\s+", " ")
                .strip();

        String[] words = line.split(" ");
        if (words.length > MAX_WORDS) {
            // Check if there is a natural sentence ending (. ! ?) within MAX_WORDS
            int lastPunct = -1;
            int count = 0;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == ' ') {
                    count++;
                    if (count >= MAX_WORDS) {
                        break;
                    }
                }
                if (c == '.' || c == '!' || c == '?') {
                    lastPunct = i;
                }
            }
            if (lastPunct > 20) {
                line = line.substring(0, lastPunct + 1).strip();
            } else {
                line = String.join(" ", Arrays.copyOf(words, MAX_WORDS)).replaceAll("[,;:\\-]+$", "");
            }
        }
        if (!line.isEmpty() && !line.matches(".*[.!?]$")) {
            line = line + "!";
        }
        return line;
    }
}
