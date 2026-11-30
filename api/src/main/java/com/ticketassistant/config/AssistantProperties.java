package com.ticketassistant.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param topK        how many solved tickets the vector query returns
 * @param maxDistance cosine distance above which a "similar" ticket is ignored
 */
@Validated
@ConfigurationProperties(prefix = "assistant")
public record AssistantProperties(
        @NotBlank String mlBaseUrl,
        @NotNull Duration mlTimeout,
        @Min(1) @Max(20) int topK,
        @DecimalMin("0.0") @DecimalMax("2.0") double maxDistance,
        @Valid @NotNull Llm llm) {

    /** Who writes the drafts. NONE = template drafts only (quote the closest solved ticket). */
    public enum Provider { OLLAMA, ANTHROPIC, NONE }

    public record Llm(@NotNull Provider provider, @Valid @NotNull Ollama ollama, @Valid @NotNull Anthropic anthropic) {
    }

    /**
     * @param think  reasoning effort passed to models that support it (gpt-oss: low|medium|high); blank to omit
     * @param numCtx context window to request; Ollama's default can be too small for 5 tickets + reasoning
     */
    public record Ollama(@NotBlank String baseUrl, @NotBlank String model, @NotNull Duration timeout,
                         String think, @Min(2048) int numCtx) {
    }

    public record Anthropic(String apiKey, @NotBlank String model, @Min(256) long maxTokens) {
        public boolean hasKey() {
            return apiKey != null && !apiKey.isBlank();
        }
    }
}
