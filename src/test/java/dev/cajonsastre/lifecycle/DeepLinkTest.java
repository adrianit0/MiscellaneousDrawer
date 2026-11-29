package dev.cajonsastre.lifecycle;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** C-17: los enlaces cajonsastre:// y la ruta de la ventana a la que equivalen (ADR-0036). */
class DeepLinkTest {

    @Test
    void c17_a_link_is_the_route_of_a_mini_app_its_subroute_and_its_query() {
        assertThat(DeepLink.route("cajonsastre://jira/ticket/PA-7")).isEqualTo("#/apps/jira/ticket/PA-7");
        assertThat(DeepLink.route("CajonSastre://gestask/new?ticket=PA-7&title=Arreglar%20el%20cobro&priority=Alta"))
                .isEqualTo("#/apps/gestask/new?ticket=PA-7&title=Arreglar%20el%20cobro&priority=Alta");
        assertThat(DeepLink.route("cajonsastre://repos/repo/Facturaci%C3%B3n")).isEqualTo("#/apps/repos/repo/Facturaci%C3%B3n");
        assertThat(DeepLink.route("cajonsastre://repos/repo/Facturación")).isEqualTo("#/apps/repos/repo/Facturación");
        assertThat(DeepLink.route("cajonsastre://jira")).isEqualTo("#/apps/jira");
        assertThat(DeepLink.route("cajonsastre://jira/")).isEqualTo("#/apps/jira/");
        assertThat(DeepLink.route("cajonsastre://jira?x=1")).isEqualTo("#/apps/jira?x=1");
        assertThat(DeepLink.route("cajonsastre://unknown-app/x")).as("N-01 lo trata la ventana")
                .isEqualTo("#/apps/unknown-app/x");
    }

    @Test
    void c17_the_bare_scheme_is_home() {
        assertThat(DeepLink.route("cajonsastre://")).isEqualTo(DeepLink.HOME);
        assertThat(DeepLink.route("cajonsastre:///")).isEqualTo(DeepLink.HOME);
    }

    @Test
    void c17_anything_else_is_rejected_without_repeating_the_link() {
        List<String> rejected = List.of("", "jira/ticket/PA-7", "http://127.0.0.1:47800/#/apps/jira",
                "cajonsastre:jira", "cajonsastre:////jira", "cajonsastre://Jira", "cajonsastre://j",
                "cajonsastre://-jira", "cajonsastre://jira-", "cajonsastre://" + "a".repeat(33),
                "cajonsastre://jira/../settings", "cajonsastre://jira/a/..",
                "cajonsastre://jira/a b", "cajonsastre://jira/a\tb", "cajonsastre://jira/a\nb",
                "cajonsastre://jira/a b", "cajonsastre://jira/a\u0085b", "cajonsastre://jira#x",
                "cajonsastre://jira/a\\b", "cajonsastre://jira/<b>", "cajonsastre://jira/\"x\"",
                "cajonsastre://jira/%", "cajonsastre://jira/%4", "cajonsastre://jira/%zz",
                "cajonsastre://jira/" + "a".repeat(DeepLink.MAX_LENGTH));
        for (String link : rejected) {
            assertThatThrownBy(() -> DeepLink.route(link)).as(link).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith("Enlace no válido")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("PA-7", "settings"));
        }
        assertThatThrownBy(() -> DeepLink.route(null)).isInstanceOf(IllegalArgumentException.class);
        String longest = "cajonsastre://jira/" + "a".repeat(DeepLink.MAX_LENGTH - "cajonsastre://jira/".length());
        assertThat(DeepLink.route(longest)).hasSize(DeepLink.MAX_LENGTH - "cajonsastre://".length() + "#/apps/".length());
    }

    @Test
    void c18_only_the_route_of_a_link_is_accepted() {
        assertThat(DeepLink.isRoute("#/")).isTrue();
        assertThat(DeepLink.isRoute("#/apps/jira/ticket/PA-7")).isTrue();
        assertThat(DeepLink.isRoute("#/apps/gestask/new?ticket=PA-7")).isTrue();
        for (String route : List.of("", "/", "#", "#/apps/", "#/apps/x", "#/apps/jira/../a", "#/apps/jira/a b",
                "#/settings", "#/apps/Jira", "javascript:alert(1)", "#/apps/jira/" + "a".repeat(DeepLink.MAX_LENGTH))) {
            assertThat(DeepLink.isRoute(route)).as(route).isFalse();
        }
        assertThat(DeepLink.isRoute(null)).isFalse();
    }

    @Test
    void c17_s21_the_log_only_gets_the_mini_app() {
        assertThat(DeepLink.appId("#/apps/jira/ticket/PA-7")).hasValue("jira");
        assertThat(DeepLink.appId("#/apps/gestask?ticket=PA-7")).hasValue("gestask");
        assertThat(DeepLink.appId("#/apps/repos")).hasValue("repos");
        assertThat(DeepLink.appId("#/")).isEmpty();
    }

    @Test
    void c07_c17_the_link_is_a_positional_argument() {
        assertThat(CommandLine.parse(new String[]{"cajonsastre://jira/ticket/PA-7"}))
                .isEqualTo(new CommandLine.Options(false, null, false, "#/apps/jira/ticket/PA-7"));
        assertThat(CommandLine.parse(new String[]{"--port", "47900", "cajonsastre://"}))
                .isEqualTo(new CommandLine.Options(false, 47900, false, "#/"));
        assertThat(CommandLine.parse(new String[0]).route()).isNull();
        assertThatThrownBy(() -> CommandLine.parse(new String[]{"jira/ticket/PA-7"})).hasMessageStartingWith("Enlace no válido");
        assertThatThrownBy(() -> CommandLine.parse(new String[]{"cajonsastre://jira", "cajonsastre://gestask"}))
                .hasMessageContaining("Solo se puede abrir un enlace");
        assertThatThrownBy(() -> CommandLine.parse(new String[]{"--no-window", "cajonsastre://jira"}))
                .hasMessageContaining("--no-window");
        assertThatThrownBy(() -> CommandLine.parse(new String[]{"cajonsastre://jira", "--stop"}))
                .hasMessageContaining("--stop");
        assertThatThrownBy(() -> CommandLine.parse(new String[]{"-x"})).hasMessageContaining("Opción desconocida");
        assertThat(CommandLine.USAGE).contains("cajonsastre://");
    }

    @Test
    void c18_the_window_is_raised_by_its_own_class() {
        assertThat(Desktop.raiseCommand()).containsExactly("wmctrl", "-x", "-a", Desktop.WINDOW_CLASS);
    }
}
