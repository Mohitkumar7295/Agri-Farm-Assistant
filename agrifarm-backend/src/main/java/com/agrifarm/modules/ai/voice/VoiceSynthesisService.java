package com.agrifarm.modules.ai.voice;

import lombok.Builder;
import lombok.Data;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Prepares Hindi / English advisory responses for native Text-to-Speech (TTS) playback.
 */
@Service
public class VoiceSynthesisService {

    /**
     * Normalizes advisory markdown/citations into clean spoken text and SSML for client TTS playback.
     */
    public SynthesisResult prepareForPlayback(String advisoryText, String language) {
        boolean hasDevanagari = StringUtils.hasText(advisoryText)
                && advisoryText.codePoints().anyMatch(cp -> cp >= 0x0900 && cp <= 0x097F);
        String lang = ("hi".equalsIgnoreCase(language) || hasDevanagari) ? "hi-IN" : "en-IN";
        if (!StringUtils.hasText(advisoryText)) {
            return SynthesisResult.builder()
                    .spokenText("")
                    .ssml("<speak></speak>")
                    .languageCode(lang)
                    .build();
        }

        // Strip markdown formatting, emojis, bullets, and bracketed citations for natural speech
        String spoken = advisoryText
                .replaceAll("\\[[^\\]]*\\]", "")
                .replaceAll("[\\p{So}\\p{Cn}]", " ")
                .replaceAll("[*_`#>•·]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        String escaped = spoken
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");

        String ssml = String.format("<speak><lang xml:lang=\"%s\">%s</lang></speak>", lang, escaped);

        return SynthesisResult.builder()
                .spokenText(spoken)
                .ssml(ssml)
                .languageCode(lang)
                .build();
    }

    @Data
    @Builder
    public static class SynthesisResult {
        private String spokenText;
        private String ssml;
        private String languageCode;
    }
}
