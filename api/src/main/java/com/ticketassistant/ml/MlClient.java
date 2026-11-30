package com.ticketassistant.ml;

import com.ticketassistant.config.AssistantProperties;
import com.ticketassistant.domain.DependencyUnavailableException;
import com.ticketassistant.domain.Priority;
import java.util.Map;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Calls the Python ML service for priority + embedding. */
@Component
public class MlClient {

    public record Analysis(Priority priority, double confidence, Map<String, Double> probabilities, String model, float[] embedding) {
    }

    private final RestClient rest;

    public MlClient(RestClient.Builder builder, AssistantProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.mlTimeout());
        factory.setReadTimeout(props.mlTimeout());
        this.rest = builder.baseUrl(props.mlBaseUrl()).requestFactory(factory).build();
    }

    public Analysis analyze(String subject, String body) {
        try {
            Analysis analysis = rest.post()
                    .uri("/analyze")
                    .body(Map.of("subject", subject, "body", body))
                    .retrieve()
                    .body(Analysis.class);
            if (analysis == null || analysis.priority() == null || analysis.embedding() == null) {
                throw new DependencyUnavailableException("ml-service", "empty response", null);
            }
            return analysis;
        } catch (RestClientException e) {
            throw new DependencyUnavailableException("ml-service", e.getMessage(), e);
        }
    }
}
