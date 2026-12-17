package com.jagat.clippy.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

/**
 * Strongly-typed configuration for the companion, bound from the {@code companion.*} namespace.
 */
@ConfigurationProperties(prefix = "companion")
public record CompanionProperties(
        @DefaultValue("Jagat") String userName,
        @DefaultValue("/salman_3d_walk.gif") String characterGif,
        Gemini gemini,
        ElevenLabs elevenlabs) {

    public record Gemini(
            String apiKey,
            @DefaultValue("https://generativelanguage.googleapis.com") String baseUrl,
            @DefaultValue("gemma-4-31b-it") String model,
            @DefaultValue List<String> fallbackModels,
            @DefaultValue("20s") Duration timeout) {

        public boolean enabled() {
            return apiKey != null && !apiKey.isBlank();
        }

        /** Primary model followed by fallbacks, in the order they should be tried. */
        public List<String> modelChain() {
            return Stream.concat(Stream.of(model), fallbackModels.stream())
                    .filter(m -> m != null && !m.isBlank())
                    .distinct()
                    .toList();
        }
    }

    public record ElevenLabs(
            String apiKey,
            @DefaultValue("https://api.elevenlabs.io") String baseUrl,
            @DefaultValue("pNInz6obpgDQGcFmaJgB") String voiceId,
            @DefaultValue("eleven_multilingual_v2") String modelId,
            @DefaultValue("30s") Duration timeout) {

        public boolean enabled() {
            return apiKey != null && !apiKey.isBlank() && voiceId != null && !voiceId.isBlank();
        }
    }
}
