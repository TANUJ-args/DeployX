package com.deployx.controlplane.service;

import com.deployx.controlplane.exception.CaddyIntegrationException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class CaddyAdminClient {

    private final RestClient restClient;
    private final String adminUrl;
    private final String serverName;

    @Autowired
    public CaddyAdminClient(
            RestClient.Builder restClientBuilder,
            @Value("${deployx.routing.caddy-admin-url:http://localhost:2019}") String adminUrl,
            @Value("${deployx.routing.route-server-name:srv0}") String serverName) {
        this.adminUrl = stripTrailingSlash(adminUrl);
        this.serverName = serverName;
        this.restClient = restClientBuilder.baseUrl(this.adminUrl).build();
    }

    public void upsertRoute(String routeId, String hostname, String upstreamAddress) {
        Map<String, Object> route = buildRoutePayload(routeId, hostname, upstreamAddress);
        try {
            restClient.patch()
                    .uri("/id/{routeId}", routeId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(route)
                    .retrieve()
                    .toBodilessEntity();
            return;
        } catch (HttpClientErrorException.NotFound ignored) {
            // Route does not exist yet; create it below.
        } catch (RestClientException ex) {
            throw new CaddyIntegrationException("Failed to update Caddy route " + routeId + " at " + adminUrl, ex);
        }

        try {
            // Insert ahead of the default :80 catch-all route in Caddy (PUT on an array index inserts).
            restClient.put()
                    .uri("/config/apps/http/servers/{serverName}/routes/0", serverName)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(route)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND || ex.getStatusCode() == HttpStatus.BAD_REQUEST) {
                bootstrapServerWithRoute(route);
                return;
            }
            throw new CaddyIntegrationException("Failed to create Caddy route " + routeId + " at " + adminUrl, ex);
        } catch (RestClientException ex) {
            throw new CaddyIntegrationException("Failed to create Caddy route " + routeId + " at " + adminUrl, ex);
        }
    }

    public void removeRoute(String routeId) {
        try {
            restClient.delete()
                    .uri("/id/{routeId}", routeId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound ignored) {
            // Already removed.
        } catch (RestClientException ex) {
            throw new CaddyIntegrationException("Failed to remove Caddy route " + routeId + " at " + adminUrl, ex);
        }
    }

    public Optional<JsonNode> getRoute(String routeId) {
        try {
            JsonNode body = restClient.get()
                    .uri("/id/{routeId}", routeId)
                    .retrieve()
                    .body(JsonNode.class);
            return Optional.ofNullable(body);
        } catch (HttpClientErrorException.NotFound ignored) {
            return Optional.empty();
        } catch (RestClientException ex) {
            throw new CaddyIntegrationException("Failed to read Caddy route " + routeId + " at " + adminUrl, ex);
        }
    }

    private void bootstrapServerWithRoute(Map<String, Object> route) {
        Map<String, Object> serverConfig = Map.of(
                "listen", List.of(":80"),
                "routes", List.of(route)
        );
        try {
            restClient.put()
                    .uri("/config/apps/http/servers/{serverName}", serverName)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(serverConfig)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException ex) {
            throw new CaddyIntegrationException(
                    "Failed to bootstrap Caddy HTTP server '" + serverName + "' at " + adminUrl, ex);
        }
    }

    private Map<String, Object> buildRoutePayload(String routeId, String hostname, String upstreamAddress) {
        return Map.of(
                "@id", routeId,
                "match", List.of(Map.of("host", List.of(hostname))),
                "handle", List.of(Map.of(
                        "handler", "reverse_proxy",
                        "upstreams", List.of(Map.of("dial", upstreamAddress))
                )),
                "terminal", true
        );
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
