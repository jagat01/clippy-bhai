package com.jagat.clippy.dialogue;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudBhaiDialogueServiceTest {

    @Test
    void testSanitizePreservesCompleteSentence() {
        String raw = "Jagat, code baad mein push karna, pehle ek glass paani pi le warna dimag ka heap memory full ho jayega bhai!";
        String sanitized = CloudBhaiDialogueService.sanitize(raw);
        assertEquals(raw, sanitized);
        assertTrue(sanitized.endsWith("!"));
    }

    @Test
    void testSanitizeStripsPrefixAndMarkdown() {
        String raw = "**Bhai:** \"Jagat, production baad mein fix kar, pehle paani pi le bro!\"";
        String sanitized = CloudBhaiDialogueService.sanitize(raw);
        assertEquals("Jagat, production baad mein fix kar, pehle paani pi le bro!", sanitized);
    }

    @Test
    void testSanitizeAddsPunctuationIfMissing() {
        String raw = "Jagat pehle paani pi le";
        String sanitized = CloudBhaiDialogueService.sanitize(raw);
        assertEquals("Jagat pehle paani pi le!", sanitized);
    }

    @Test
    void testSanitizeHandlesTrimmingAtPunctuationBoundary() {
        String longText = "Jagat, pehle paani pi le bro warna system crash ho jayega! Aur sun, baad mein coffee mat peena warna neend ud jayegi aur bugs aur badh jayenge tension mein!";
        String sanitized = CloudBhaiDialogueService.sanitize(longText);
        assertFalse(sanitized.isBlank());
        assertFalse(sanitized.contains(",!"));
        assertFalse(sanitized.contains("-!"));
    }

    @Test
    void testLiveGeminiDialogueGeneration() {
        String apiKey = System.getenv("GEMINI_API_KEY");
        org.junit.jupiter.api.Assumptions.assumeTrue(apiKey != null && !apiKey.isBlank(), "GEMINI_API_KEY not set");
        org.springframework.web.client.RestClient restClient = org.springframework.web.client.RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com")
                .build();
        var gemini = new com.jagat.clippy.config.CompanionProperties.Gemini(
                apiKey,
                "https://generativelanguage.googleapis.com",
                "gemini-3.5-flash-lite",
                java.util.List.of("gemini-3.5-flash-lite"),
                java.time.Duration.ofSeconds(20)
        );
        var properties = new com.jagat.clippy.config.CompanionProperties("Jagat", "/Surprise What Sticker by Salman Khan Films.gif", gemini, null);
        var service = new CloudBhaiDialogueService(restClient, properties);

        String dialogue = service.generateDialogue();
        System.out.println("LIVE GEMINI GENERATED DIALOGUE: " + dialogue);
        org.junit.jupiter.api.Assertions.assertNotNull(dialogue);
        org.junit.jupiter.api.Assertions.assertFalse(dialogue.isBlank());
        org.junit.jupiter.api.Assertions.assertTrue(dialogue.endsWith("!") || dialogue.endsWith("."));
        org.junit.jupiter.api.Assertions.assertFalse(dialogue.equals(CloudBhaiDialogueService.FALLBACK_DIALOGUE));
    }
}
