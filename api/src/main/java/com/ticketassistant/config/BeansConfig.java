package com.ticketassistant.config;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.ticketassistant.llm.ClaudeReplyDrafter;
import com.ticketassistant.llm.OllamaReplyDrafter;
import com.ticketassistant.llm.ReplyDrafter;
import com.ticketassistant.llm.TemplateReplyDrafter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.client.RestClient;

@Configuration
public class BeansConfig {
    private static final Logger log = LoggerFactory.getLogger(BeansConfig.class);

    @Bean
    TemplateReplyDrafter templateReplyDrafter() {
        return new TemplateReplyDrafter();
    }

    /** Picks the drafter from assistant.llm.provider (LLM_PROVIDER): ollama (default), anthropic or none. */
    @Bean
    @Primary
    ReplyDrafter replyDrafter(AssistantProperties props, TemplateReplyDrafter template, RestClient.Builder restBuilder) {
        AssistantProperties.Llm llm = props.llm();
        return switch (llm.provider()) {
            case OLLAMA -> OllamaReplyDrafter.create(restBuilder, llm.ollama());
            case ANTHROPIC -> {
                if (!llm.anthropic().hasKey()) {
                    log.warn("LLM_PROVIDER=anthropic but ANTHROPIC_API_KEY is not set: using template drafts");
                    yield template;
                }
                log.info("Drafting replies with {} via the Anthropic API", llm.anthropic().model());
                yield new ClaudeReplyDrafter(AnthropicOkHttpClient.builder().apiKey(llm.anthropic().apiKey()).build(),
                        llm.anthropic().model(), llm.anthropic().maxTokens());
            }
            case NONE -> {
                log.info("LLM_PROVIDER=none: drafts quote the closest solved ticket");
                yield template;
            }
        };
    }

    @Bean
    ApplicationRunner llmStartupCheck(ReplyDrafter drafter) {
        return args -> {
            if (drafter instanceof OllamaReplyDrafter ollama) {
                ollama.logAvailability();
            }
        };
    }
}
