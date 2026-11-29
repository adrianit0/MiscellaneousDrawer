package dev.cajonsastre.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.http.LocalSecurity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** C-18, N-18: un enlace llega a la ventana abierta más reciente por el evento open, y esta se trae al frente. */
class OpenApiTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern OPEN = Pattern.compile("event: open\ndata: \\{\"id\":(\\d+),");

    final AtomicInteger raised = new AtomicInteger();
    Presence presence;
    TestApi api;

    @BeforeEach
    void start() {
        presence = new Presence(() -> { }, Duration.ofSeconds(30), () -> null);
        api = TestApi.start(List.of(new LifecycleApi(presence, () -> { }, raised::incrementAndGet,
                Duration.ofMillis(300))));
    }

    @AfterEach
    void stop() {
        api.close();
        presence.close();
    }

    /**
     * Una ventana: el canal /api/events abierto y lo que va llegando por él. Confirma cada evento open, como
     * presence.ts, salvo que sea una que se cerró y el servidor aún no lo sabe (C-04).
     */
    private final class Window implements AutoCloseable {
        final StringBuffer received = new StringBuffer();
        final InputStream body;
        final boolean confirms;
        int confirmed;

        Window() throws Exception {
            this(true);
        }

        Window(boolean confirms) throws Exception {
            this.confirms = confirms;
            int before = presence.connections();
            body = HttpClient.newHttpClient().sendAsync(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + "/api/events"))
                            .header(LocalSecurity.TOKEN_HEADER, TestApi.TOKEN)
                            .header("Accept", "text/event-stream").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()).get(5, TimeUnit.SECONDS).body();
            CompletableFuture.runAsync(() -> {
                byte[] buffer = new byte[1024];
                int n;
                try {
                    while ((n = body.read(buffer)) > 0) {
                        received.append(new String(buffer, 0, n, StandardCharsets.UTF_8));
                        confirm();
                    }
                } catch (IOException e) {
                    // Cerrada.
                }
            });
            waitFor(() -> presence.connections() == before + 1);
        }

        private void confirm() {
            Matcher m = OPEN.matcher(received);
            int seen = 0;
            while (m.find()) {
                if (++seen > confirmed && confirms) {
                    confirmed = seen;
                    api.post("/api/open/ack", "{\"id\":" + m.group(1) + "}");
                }
            }
        }

        boolean got(String text) throws InterruptedException {
            waitFor(() -> received.toString().contains(text));
            return received.toString().contains(text);
        }

        @Override
        public void close() throws IOException {
            body.close();
        }
    }

    private HttpResponse<String> open(String route) throws Exception {
        return api.post("/api/open", JSON.writeValueAsString(Map.of("route", route)));
    }

    @Test
    void c18_n18_the_route_goes_to_the_newest_window_which_is_raised() throws Exception {
        try (Window older = new Window(); Window newer = new Window()) {
            HttpResponse<String> r = open("#/apps/jira/ticket/PA-7");
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(TestApi.json(r).path("delivered").asBoolean()).isTrue();
            assertThat(newer.got("event: open\ndata: {\"id\":1,\"route\":\"#/apps/jira/ticket/PA-7\"}")).isTrue();
            assertThat(older.received.toString()).doesNotContain("event: open");
            assertThat(raised).hasValue(1);

            assertThat(TestApi.json(open("#/")).path("delivered").asBoolean()).isTrue();
            assertThat(newer.got("{\"id\":2,\"route\":\"#/\"}")).isTrue();
            assertThat(raised).hasValue(2);
        }
    }

    @Test
    void c18_a_window_that_does_not_confirm_is_closed_and_the_previous_one_gets_the_link() throws Exception {
        try (Window older = new Window(); Window gone = new Window(false)) {
            HttpResponse<String> r = open("#/apps/repos/repo/api");
            assertThat(TestApi.json(r).path("delivered").asBoolean()).isTrue();
            assertThat(gone.got("#/apps/repos/repo/api")).isTrue();
            assertThat(older.got("#/apps/repos/repo/api")).isTrue();
            assertThat(raised).hasValue(1);
            waitFor(() -> presence.connections() == 1);
            assertThat(presence.connections()).as("la que no confirmó se da por cerrada").isEqualTo(1);
        }
        try (Window gone = new Window(false)) {
            assertThat(TestApi.json(open("#/apps/jira")).path("delivered").asBoolean()).isFalse();
            assertThat(raised).hasValue(1);
        }
    }

    @Test
    void c18_a_confirmation_that_is_not_awaited_has_no_effect() throws Exception {
        for (String body : List.of("{\"id\":99}", "{}", "{\"id\":\"x\"}")) {
            HttpResponse<String> r = api.post("/api/open/ack", body);
            assertThat(r.statusCode()).as(body).isEqualTo(200);
        }
        assertThat(raised).hasValue(0);
    }

    @Test
    void c18_without_windows_it_says_so_and_raises_nothing() throws Exception {
        HttpResponse<String> r = open("#/apps/gestask/ticket/PA-7");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(TestApi.json(r).path("delivered").asBoolean()).isFalse();
        assertThat(raised).hasValue(0);
    }

    @Test
    void c18_a_closed_window_does_not_receive_it_and_the_previous_one_does() throws Exception {
        try (Window older = new Window()) {
            Window newer = new Window();
            newer.close();
            waitFor(() -> presence.connections() == 1);
            assertThat(TestApi.json(open("#/apps/repos/repo/api")).path("delivered").asBoolean()).isTrue();
            assertThat(older.got("#/apps/repos/repo/api")).isTrue();
        }
    }

    @Test
    void c17_c18_a_route_that_is_not_the_one_of_a_link_is_rejected() throws Exception {
        try (Window window = new Window()) {
            for (String route : List.of("", "#/settings", "#/apps/jira/../x", "#/apps/jira/a b", "javascript:x")) {
                HttpResponse<String> r = open(route);
                assertThat(r.statusCode()).as(route).isEqualTo(400);
                assertThat(TestApi.json(r).path("code").asText()).isEqualTo("invalid_route");
            }
            for (String body : List.of("{}", "null", "{\"route\":5}")) {
                assertThat(TestApi.json(api.post("/api/open", body)).path("code").asText()).isEqualTo("invalid_route");
            }
            Thread.sleep(200);
            assertThat(window.received.toString()).doesNotContain("event: open");
            assertThat(raised).hasValue(0);
        }
    }

    @Test
    void s12_c18_without_the_token_nothing_is_opened() throws Exception {
        HttpResponse<String> r = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + "/api/open"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"route\":\"#/\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(raised).hasValue(0);
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }
}
