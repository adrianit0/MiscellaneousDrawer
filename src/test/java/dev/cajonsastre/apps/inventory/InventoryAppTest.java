package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import dev.cajonsastre.ShellDatabase;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.catalog.AppCatalog;
import dev.cajonsastre.catalog.AppPaths;
import dev.cajonsastre.catalog.AppRegistry;
import dev.cajonsastre.messages.MessageCenter;
import dev.cajonsastre.platform.AppCategory;
import dev.cajonsastre.platform.AppColor;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.Store;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** «Inventario» por su API, con el buzón real: IN-01 a IN-07, IN-10 (orden), IN-14 e IN-15. Datos inventados. */
class InventoryAppTest {

    private static final String ITEMS = "/api/apps/inventory/items";

    @TempDir
    Path dir;
    Store shell;
    MessageCenter center;
    AppRegistry registry;
    TestApi api;

    private static AppManifest manifest(String id) {
        return new AppManifest(id, "Prueba " + id, "Prueba", "app", AppColor.BLUE, AppCategory.LEISURE, List.of(), false);
    }

    @BeforeEach
    void start() {
        shell = ShellDatabase.open(dir.resolve("cajonsastre.db"), dir.resolve("backups"));
        center = new MessageCenter(shell, Clock.fixed(Instant.parse("2026-11-21T07:10:00Z"), ZoneOffset.UTC), id -> true);
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new InventoryApp())), paths,
                Clock.fixed(Instant.parse("2026-11-21T07:10:00Z"), ZoneOffset.UTC),
                m -> (title, text, kind, path) -> { }, m -> name -> null, center::forApp);
        api = TestApi.start(List.of(registry));
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
        shell.close();
    }

    private void chest(String chest, String... items) {
        center.forApp(manifest("lootboxes")).send("inventory", "chest-rewards",
                "{\"chest\":\"" + chest + "\",\"items\":[" + String.join(",", items) + "]}");
    }

    private static String item(String id, String name, String rarity) {
        return "{\"id\":\"" + id + "\",\"name\":\"" + name + "\",\"rarity\":\"" + rarity + "\"}";
    }

    private List<String> items() {
        List<String> out = new ArrayList<>();
        for (JsonNode i : TestApi.json(api.get(ITEMS)).get("items")) {
            out.add(i.get("id").asText() + " " + i.get("rarity").asText() + " ×" + i.get("count").asInt());
        }
        return out;
    }

    // --- Pokédex ---

    private static String entry(int number, String name, String rarity) {
        return "{\"number\":" + number + ",\"name\":\"" + name + "\",\"genus\":\"Criatura inventada\","
                + "\"description\":\"Vive en las pruebas.\",\"types\":[\"Papel\",\"Tinta\"],\"height\":7,\"weight\":69,"
                + "\"rarity\":\"" + rarity + "\",\"sprite\":\"data:image/png;base64,AAAA\"}";
    }

    private static String pokemon(int number) {
        return "{\"id\":\"pokemon-%03d\",\"name\":\"Criatura\",\"rarity\":\"rare\",\"pokemon\":%d}".formatted(number, number);
    }

    private void pokedex(String... entries) {
        center.forApp(manifest("lootboxes")).send("inventory", "pokedex",
                "{\"entries\":[" + String.join(",", entries) + "]}");
    }

    private JsonNode entries() {
        return TestApi.json(api.get("/api/apps/inventory/pokedex")).get("entries");
    }

    @Test
    void in06_in14_entries_are_listed_by_number_and_a_repeated_one_replaces_the_previous() {
        assertThat(entries()).isEmpty();
        pokedex(entry(3, "Tercera", "epic"), entry(1, "Primera", "rare"));
        pokedex(entry(2, "Segunda", "mythic"), entry(1, "Primera corregida", "rare"));
        chest("c1", pokemon(1), pokemon(2));

        JsonNode list = entries();
        assertThat(list).extracting(e -> e.get("number").asInt()).containsExactly(1, 2, 3);
        assertThat(list.get(0).get("caught").get("name").asText()).isEqualTo("Primera corregida");
        assertThat(list.get(0).get("caught").get("caughtAt").asText()).isEqualTo("2026-11-21T07:10:00Z");
        // IN-03: una rareza desconocida es «common».
        assertThat(list.get(1).get("caught").get("rarity").asText()).isEqualTo("common");
    }

    @Test
    void in15_a_missing_pokemon_gives_only_its_number_and_its_sprite() {
        pokedex(entry(4, "Secreta", "rare"));
        String body = api.get("/api/apps/inventory/pokedex").body();
        assertThat(TestApi.json(api.get("/api/apps/inventory/pokedex")).get("entries").get(0).get("caught").isNull()).isTrue();
        assertThat(body).contains("\"number\":4").contains("\"sprite\"").doesNotContain("Secreta", "rare", "Papel");
    }

    @Test
    void in07_a_pokemon_is_not_an_item_and_can_arrive_before_its_entry() {
        chest("c1", pokemon(7), item("orb-blue", "Orbe azul", "rare"));
        chest("c2", pokemon(7));
        assertThat(items()).containsExactly("orb-blue rare ×1");
        assertThat(entries()).isEmpty();

        pokedex(entry(7, "Séptima", "rare"));
        assertThat(entries().get(0).get("caught").get("name").asText()).isEqualTo("Séptima");
    }

    @Test
    void in04_invalid_entries_and_pokemon_discard_the_whole_message() {
        pokedex(entry(1, "Primera", "rare"), entry(152, "De otra generación", "rare"));
        pokedex(entry(1, "", "rare"));
        pokedex(entry(1, "Primera", "rare").replace("data:image/png;base64,", "https://example.test/"));
        pokedex(entry(1, "Primera", "rare").replace("\"Papel\",\"Tinta\"", ""));
        center.forApp(manifest("lootboxes")).send("inventory", "pokedex", "{}");
        center.forApp(manifest("gestask")).send("inventory", "pokedex", "{\"entries\":[" + entry(1, "Primera", "rare") + "]}");
        chest("c1", item("orb-blue", "Orbe azul", "rare"), pokemon(152));

        assertThat(entries()).isEmpty();
        assertThat(items()).isEmpty();
        assertThat(center.forApp(manifest("inventory")).pending()).isEmpty();
    }

    @Test
    void in01_in10_adds_each_item_and_lists_them_from_the_best_rarity() {
        chest("c1", item("orb-white", "Orbe blanco", "common"), item("orb-white", "Orbe blanco", "common"),
                item("orb-blue", "Orbe azul", "rare"));
        chest("c2", item("orb-gold", "Orbe dorado", "legendary"), item("orb-green", "Orbe verde", "uncommon"));

        assertThat(items()).containsExactly("orb-gold legendary ×1", "orb-blue rare ×1", "orb-green uncommon ×1",
                "orb-white common ×2");
        JsonNode first = TestApi.json(api.get(ITEMS)).get("items").get(0);
        assertThat(first.get("name").asText()).isEqualTo("Orbe dorado");
        assertThat(first.get("firstAt").asText()).isEqualTo("2026-11-21T07:10:00Z");
        assertThat(first.get("lastAt").asText()).isEqualTo("2026-11-21T07:10:00Z");
    }

    @Test
    void in02_a_chest_is_added_only_once() {
        chest("c1", item("orb-white", "Orbe blanco", "common"));
        chest("c1", item("orb-white", "Orbe blanco", "common"));
        assertThat(items()).containsExactly("orb-white common ×1");
        chest("c1", item("orb-white", "Orbe blanco", "common"));
        assertThat(items()).containsExactly("orb-white common ×1");
    }

    @Test
    void in03_name_and_rarity_come_from_the_last_message_and_an_unknown_rarity_is_common() {
        chest("c1", item("orb-white", "Orbe blanco", "common"));
        chest("c2", item("orb-white", "Orbe nacarado", "rare"));
        chest("c3", item("star", "Estrella", "mythic"));

        JsonNode list = TestApi.json(api.get(ITEMS)).get("items");
        assertThat(items()).containsExactly("orb-white rare ×2", "star common ×1");
        assertThat(list.get(0).get("name").asText()).isEqualTo("Orbe nacarado");
    }

    @Test
    void in04_in05_invalid_messages_are_discarded_and_confirmed() {
        center.forApp(manifest("gestask")).send("inventory", "chest-rewards",
                "{\"chest\":\"c1\",\"items\":[" + item("orb-white", "Orbe blanco", "common") + "]}");
        center.forApp(manifest("lootboxes")).send("inventory", "other", "{\"chest\":\"c2\",\"items\":[]}");
        center.forApp(manifest("lootboxes")).send("inventory", "chest-rewards", "{\"items\":[]}");
        center.forApp(manifest("lootboxes")).send("inventory", "chest-rewards", "{\"chest\":\"c3\"}");
        chest("c4", "{\"id\":\"orb-white\"}");
        chest("c5", "{\"name\":\"Sin id\"}");

        assertThat(items()).isEmpty();
        assertThat(center.forApp(manifest("inventory")).pending()).isEmpty();
        // Un cofre descartado no queda marcado como recibido.
        chest("c4", item("orb-white", "Orbe blanco", "common"));
        assertThat(items()).containsExactly("orb-white common ×1");
    }
}
