package com.nextgen.claims.gorules;

import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Calls a self-hosted GoRules decision service over REST. GoRules does not
 * publish an official Java/JVM SDK (confirmed bindings are Node.js, Python,
 * Rust) — this client assumes the GoRules server exposes a REST evaluation
 * endpoint per decision graph, shaped as: POST {baseUrl}/api/decisions/{key}/evaluate
 * with a JSON body of input fields, returning a JSON body of output fields.
 *
 * VERIFY AND ADJUST against the actual GoRules server version installed on
 * the target machine before relying on this — the path template is
 * configurable via `gorules.evaluate-path-template` in application.yml
 * specifically so this can be corrected without a code change.
 */
@Component
public class GoRulesClient {

    private final RestClient restClient;
    private final GoRulesProperties properties;

    public GoRulesClient(GoRulesProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .build();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> evaluate(String decisionKey, Map<String, Object> input) {
        String path = properties.getEvaluatePathTemplate().replace("{key}", decisionKey);
        return restClient.post()
                .uri(path)
                .body(input)
                .retrieve()
                .body(Map.class);
    }
}
