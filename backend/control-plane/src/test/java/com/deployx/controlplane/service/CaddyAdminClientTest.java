package com.deployx.controlplane.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class CaddyAdminClientTest {

    private MockRestServiceServer server;
    private CaddyAdminClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CaddyAdminClient(builder, "http://localhost:2019", "srv0");
    }

    @Test
    void upsertRoutePatchesExistingRoute() {
        server.expect(requestTo("http://localhost:2019/id/deployx-project-1"))
                .andExpect(method(HttpMethod.PATCH))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andRespond(withSuccess());

        client.upsertRoute("deployx-project-1", "app.localhost", "host.docker.internal:49152");
        server.verify();
    }

    @Test
    void upsertRouteInsertsRouteAtIndexZeroAheadOfCatchAllWhenPatchReturnsNotFound() {
        server.expect(requestTo("http://localhost:2019/id/deployx-project-1"))
                .andExpect(method(HttpMethod.PATCH))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        server.expect(requestTo("http://localhost:2019/config/apps/http/servers/srv0/routes/0"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andRespond(withSuccess());

        client.upsertRoute("deployx-project-1", "app.localhost", "host.docker.internal:49152");
        server.verify();
    }

    @Test
    void upsertRouteBootstrapsServerWhenRoutesEndpointReturnsNotFound() {
        server.expect(requestTo("http://localhost:2019/id/deployx-project-1"))
                .andExpect(method(HttpMethod.PATCH))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        server.expect(requestTo("http://localhost:2019/config/apps/http/servers/srv0/routes/0"))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        server.expect(requestTo("http://localhost:2019/config/apps/http/servers/srv0"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andRespond(withSuccess());

        client.upsertRoute("deployx-project-1", "app.localhost", "host.docker.internal:49152");
        server.verify();
    }

    @Test
    void removeRouteIgnoresNotFound() {
        server.expect(requestTo("http://localhost:2019/id/deployx-project-1"))
                .andExpect(method(HttpMethod.DELETE))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        client.removeRoute("deployx-project-1");
        server.verify();
    }

    @Test
    void getRouteReturnsParsedJsonOrEmpty() {
        server.expect(requestTo("http://localhost:2019/id/deployx-project-1"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"@id\":\"deployx-project-1\"}", MediaType.APPLICATION_JSON));

        Optional<JsonNode> found = client.getRoute("deployx-project-1");
        assertThat(found).isPresent();
        assertThat(found.get().get("@id").asText()).isEqualTo("deployx-project-1");
        server.verify();
    }
}
