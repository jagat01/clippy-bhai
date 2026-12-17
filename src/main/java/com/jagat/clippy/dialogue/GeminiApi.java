package com.jagat.clippy.dialogue;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Java 21 record hierarchy mirroring the Google AI Studio {@code models.generateContent} JSON contract.
 */
public final class GeminiApi {

    private GeminiApi() {
    }

    // ---------------------------------------------------------------- request

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GenerateContentRequest(List<Content> contents, GenerationConfig generationConfig) {

        public static GenerateContentRequest ofUserPrompt(String prompt, GenerationConfig config) {
            return new GenerateContentRequest(List.of(Content.user(prompt)), config);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GenerationConfig(Double temperature, Double topP, Integer topK, Integer maxOutputTokens) {
    }

    // ---------------------------------------------------------------- shared

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Content(String role, List<Part> parts) {

        public static Content user(String text) {
            return new Content("user", List.of(new Part(text)));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Part(String text, Boolean thought) {

        public Part(String text) {
            this(text, null);
        }
    }

    // ---------------------------------------------------------------- response

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GenerateContentResponse(List<Candidate> candidates, PromptFeedback promptFeedback) {

        /** Concatenated text of the first candidate, if any text was produced. */
        public Optional<String> firstText() {
            if (candidates == null || candidates.isEmpty()) {
                return Optional.empty();
            }
            Content content = candidates.getFirst().content();
            if (content == null || content.parts() == null) {
                return Optional.empty();
            }
            String text = content.parts().stream()
                    .filter(p -> !Boolean.TRUE.equals(p.thought()))
                    .map(Part::text)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining());
            return text.isBlank() ? Optional.empty() : Optional.of(text);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Candidate(Content content, String finishReason, Integer index) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PromptFeedback(String blockReason) {
    }
}
