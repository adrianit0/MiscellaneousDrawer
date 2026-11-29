package dev.cajonsastre.catalog;

import dev.cajonsastre.TestApi;
import dev.cajonsastre.http.LocalSecurity;
import dev.cajonsastre.platform.AppContext;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.AppRoutes;
import dev.cajonsastre.platform.MiniApp;
import io.javalin.http.Handler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** P-34, S-12, S-13, ADR-0038: las rutas del cliente externo de una mini app, con el servidor real. */
class ExternalClientTest {

    static final String ORIGIN = "chrome-extension://abcdefghijklmnopabcdefghijklmnop";
    static final String KEY = "clave-de-prueba";
    private static final Handler OK = ctx -> ctx.result("ok");

    /** Una mini app con una ruta normal y dos externas. */
    static final class WithClient implements MiniApp {
        @Override
        public AppManifest manifest() {
            return FixtureApps.manifest("fixture-client", false);
        }

        @Override
        public void start(AppContext context, AppRoutes routes) {
            routes.get("/normal", OK);
            routes.external(ORIGIN, KEY::equals).get("/next", OK).post("/result", OK);
        }
    }

    @TempDir
    Path dir;
    AppRegistry registry;
    TestApi api;
    final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new WithClient())), paths, Clock.systemUTC());
        api = TestApi.start(List.of(registry));
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
    }

    private int send(String method, String path, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        headers.forEach(b::header);
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void p34_external_routes_accept_the_key_with_its_origin_or_without_origin() throws Exception {
        String next = "/api/apps/fixture-client/external/next";
        String result = "/api/apps/fixture-client/external/result";
        assertThat(send("GET", next, Map.of(LocalSecurity.KEY_HEADER, KEY))).isEqualTo(200);
        assertThat(send("GET", next, Map.of(LocalSecurity.KEY_HEADER, KEY, "Origin", ORIGIN))).isEqualTo(200);
        assertThat(send("POST", result, Map.of(LocalSecurity.KEY_HEADER, KEY, "Origin", ORIGIN))).isEqualTo(200);
    }

    @Test
    void p34_s12_external_routes_reject_a_missing_or_wrong_key_and_the_session_token() throws Exception {
        String next = "/api/apps/fixture-client/external/next";
        assertThat(send("GET", next, Map.of())).isEqualTo(403);
        assertThat(send("GET", next, Map.of(LocalSecurity.KEY_HEADER, "otra"))).isEqualTo(403);
        assertThat(send("GET", next, Map.of(LocalSecurity.TOKEN_HEADER, TestApi.TOKEN))).isEqualTo(403);
    }

    @Test
    void p34_s13_external_routes_reject_other_origins_in_any_method() throws Exception {
        String next = "/api/apps/fixture-client/external/next";
        String app = "http://127.0.0.1:" + api.port();
        assertThat(send("GET", next, Map.of(LocalSecurity.KEY_HEADER, KEY, "Origin", "https://evil.example"))).isEqualTo(403);
        assertThat(send("GET", next, Map.of(LocalSecurity.KEY_HEADER, KEY, "Origin", app))).isEqualTo(403);
        assertThat(send("POST", "/api/apps/fixture-client/external/result",
                Map.of(LocalSecurity.KEY_HEADER, KEY, "Origin", "chrome-extension://ponmlkjihgfedcbaponmlkjihgfedcba")))
                .isEqualTo(403);
    }

    @Test
    void p34_the_key_is_not_valid_on_the_other_routes() throws Exception {
        assertThat(send("GET", "/api/apps/fixture-client/normal", Map.of(LocalSecurity.KEY_HEADER, KEY))).isEqualTo(403);
        assertThat(api.get("/api/apps/fixture-client/normal").statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/catalog", Map.of(LocalSecurity.KEY_HEADER, KEY))).isEqualTo(403);
    }

    @Test
    void p34_one_client_per_app_with_a_valid_origin_and_external_space_is_its_own() {
        AppRoutes routes = new AppRoutes("tasks");
        assertThatThrownBy(() -> routes.external("https://evil.example", k -> true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> routes.external("chrome-extension://ABCDEFGHIJKLMNOPABCDEFGHIJKLMNOP", k -> true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> routes.get("/external/next", OK)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> routes.get("/external", OK)).isInstanceOf(IllegalArgumentException.class);
        assertThat(routes.get("/externals", OK).routes()).hasSize(1);

        AppRoutes.External external = routes.external(ORIGIN, k -> true);
        assertThatThrownBy(() -> routes.external(ORIGIN, k -> true)).isInstanceOf(IllegalStateException.class);
        external.get("/next", OK);
        assertThatThrownBy(() -> external.get("/../catalog", OK)).isInstanceOf(IllegalArgumentException.class);
        assertThat(routes.routes()).extracting(AppRoutes.Route::path)
                .containsExactly("/api/apps/tasks/externals", "/api/apps/tasks/external/next");
        assertThat(routes.externalClient()).get().extracting(AppRoutes.ExternalClient::prefix)
                .isEqualTo("/api/apps/tasks/external/");
    }

    @Test
    void p34_a_key_check_that_throws_is_a_forbidden_request() throws Exception {
        api.close();
        registry.close();
        MiniApp broken = new MiniApp() {
            @Override
            public AppManifest manifest() {
                return FixtureApps.manifest("fixture-badkey", false);
            }

            @Override
            public void start(AppContext context, AppRoutes routes) {
                routes.external(ORIGIN, k -> {
                    throw new IllegalStateException("roto");
                }).get("/next", OK);
            }
        };
        AppPaths paths = new AppPaths(dir.resolve("data2"), dir.resolve("config2"), dir.resolve("backups2"));
        registry = AppRegistry.start(new AppCatalog(List.of(broken)), paths, Clock.systemUTC());
        api = TestApi.start(List.of(registry));
        assertThat(send("GET", "/api/apps/fixture-badkey/external/next", Map.of(LocalSecurity.KEY_HEADER, KEY)))
                .isEqualTo(403);
    }
}
