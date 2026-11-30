package com.agrifarm.modules.ai.voice;

import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Set;

/**
 * Hindi / English Speech-to-Text (STT) transcription service backed by Gemini Multimodal audio.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VoiceTranscriptionService {

    public static final long MAX_AUDIO_SIZE_BYTES = 10L * 1024 * 1024;
    private static final Set<String> ALLOWED_AUDIO_TYPES = Set.of(
            "audio/wav", "audio/x-wav", "audio/mpeg", "audio/mp3", "audio/webm", "audio/ogg"
    );

    private final ObjectProvider<ChatClient.Builder> chatClientBuilderProvider;

    public TranscriptionResult transcribe(MultipartFile audioFile, String languageHint) {
        if (audioFile == null || audioFile.isEmpty()) {
            throw new IllegalArgumentException("Audio file must not be empty");
        }
        if (audioFile.getSize() > MAX_AUDIO_SIZE_BYTES) {
            throw new IllegalArgumentException("Audio file exceeds maximum allowed size of 10 MB");
        }
        String rawContentType = audioFile.getContentType() != null ? audioFile.getContentType().toLowerCase() : "audio/wav";
        String contentType = rawContentType.contains(";") ? rawContentType.substring(0, rawContentType.indexOf(';')).trim() : rawContentType.trim();
        if (!ALLOWED_AUDIO_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("Unsupported audio format. Allowed: WAV, MP3, WEBM, OGG");
        }

        long startMs = System.currentTimeMillis();
        String lang = "hi".equalsIgnoreCase(languageHint) ? "hi" : "en";

        try {
            byte[] audioBytes = audioFile.getBytes();
            ChatClient.Builder builder = chatClientBuilderProvider.getIfAvailable();
            if (builder != null) {
                try {
                    MimeType mimeType = MimeTypeUtils.parseMimeType(contentType);
                    Media media = new Media(mimeType, new ByteArrayResource(audioBytes));
                    String instruction = "hi".equals(lang)
                            ? "Transcribe this farmer's Hindi/Hinglish agricultural audio accurately. Return only the transcribed text."
                            : "Transcribe this farmer's English agricultural audio accurately. Return only the transcribed text.";

                    String transcript = builder.build()
                            .prompt()
                            .user(u -> u.text(instruction).media(media))
                            .call()
                            .content();

                    if (StringUtils.hasText(transcript)) {
                        return TranscriptionResult.builder()
                                .text(transcript.trim())
                                .language(lang)
                                .durationMs(System.currentTimeMillis() - startMs)
                                .build();
                    }
                } catch (Exception ex) {
                    log.warn("Gemini audio transcription failed: {}", ex.getMessage());
                }
            }

            return TranscriptionResult.builder()
                    .text("")
                    .language(lang)
                    .durationMs(System.currentTimeMillis() - startMs)
                    .fallbackMessage("Configure SPRING_AI_GEMINI_API_KEY for server-side STT, or use browser Web Speech API.")
                    .build();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read audio stream: " + ex.getMessage(), ex);
        }
    }

    @Data
    @Builder
    public static class TranscriptionResult {
        private String text;
        private String language;
        private long durationMs;
        private String fallbackMessage;
    }
}
