package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.ShellDatabase;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.catalog.AppCatalog;
import dev.cajonsastre.catalog.AppPaths;
import dev.cajonsastre.catalog.AppRegistry;
import dev.cajonsastre.messages.MessageCenter;
import dev.cajonsastre.platform.AppCategory;
import dev.cajonsastre.platform.AppColor;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.Message;
import dev.cajonsastre.platform.Messages;
import dev.cajonsastre.platform.Store;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «Inventario» por su API, con el buzón real y un reloj que se mueve: IN-01 a IN-07, IN-10 (orden), IN-14, IN-15 e
 * IN-30 a IN-44. Datos inventados.
 */
class InventoryAppTest {

    private static final String ITEMS = "/api/apps/inventory/items";
    private static final String SHOP = "/api/apps/inventory/shop";
    private static final ZoneId ZONE = ZoneId.of("Europe/Madrid");

    @TempDir
    Path dir;
    Store shell;
    MessageCenter center;
    AppRegistry registry;
    TestApi api;
    volatile Instant now = Instant.parse("2026-11-21T07:10:00Z");
    final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    final AtomicBoolean lootboxesDown = new AtomicBoolean();

    private static AppManifest manifest(String id) {
        return new AppManifest(id, "Prueba " + id, "Prueba", "app", AppColor.BLUE, AppCategory.LEISURE, List.of(), false);
    }

    @BeforeEach
    void start() {
        shell = ShellDatabase.open(dir.resolve("cajonsastre.db"), dir.resolve("backups"));
        center = new MessageCenter(shell, clock, id -> true);
        startApp();
    }

    private void startApp() {
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new InventoryApp(ZONE))), paths, clock,
                m -> (title, text, kind, path) -> { }, m -> name -> null, m -> guarded(center.forApp(m)));
        api = TestApi.start(List.of(registry));
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
        shell.close();
    }

    /** El buzón de «Inventario», que no puede enviar a «Lootboxes» mientras lootboxesDown sea true. */
    private Messages guarded(Messages real) {
        return new Messages() {
            @Override
            public void send(String recipient, String type, String content) {
                if (lootboxesDown.get()) {
                    throw new IllegalStateException("Base del shell no disponible");
                }
                real.send(recipient, type, content);
            }

            @Override
            public List<Message> pending() {
                return real.pending();
            }

            @Override
            public void ack(long id) {
                real.ack(id);
            }
        };
    }

    private void restart() {
        api.close();
        registry.close();
        startApp();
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

    // --- Tokens ---

    private void at(String local) {
        now = LocalDateTime.parse(local).atZone(ZONE).toInstant();
    }

    private void points(String date, String points) {
        center.forApp(manifest("gestask")).send("inventory", "effort-points",
                "{\"date\":\"" + date + "\",\"points\":" + points + "}");
    }

    /** Los tokens disponibles y, después, los bloqueados con su hora. */
    private List<String> tokens() {
        JsonNode tokens = TestApi.json(api.get(ITEMS)).get("tokens");
        List<String> out = new ArrayList<>();
        out.add(tokens.get("available").asText());
        tokens.get("locked").forEach(l -> out.add(l.get("count").asInt() + " hasta " + l.get("unlocksAt").asText()));
        return out;
    }

    @Test
    void in33_tokens_unlock_at_8_of_the_next_day_and_show_as_locked_until_then() {
        at("2026-11-21T19:00");
        points("2026-11-21", "5.5");
        assertThat(tokens()).containsExactly("0", "5 hasta 2026-11-22T07:00:00Z");

        at("2026-11-22T07:59:59");
        points("2026-11-22", "2");
        assertThat(tokens()).containsExactly("0", "5 hasta 2026-11-22T07:00:00Z", "2 hasta 2026-11-23T07:00:00Z");
        at("2026-11-22T08:00");
        assertThat(tokens()).containsExactly("5", "2 hasta 2026-11-23T07:00:00Z");
        // No caducan.
        at("2027-03-01T09:00");
        assertThat(tokens()).containsExactly("7");
    }

    @Test
    void in31_one_token_per_whole_pe_up_to_8_and_they_are_never_taken_away() {
        points("2026-11-21", "2.9");
        assertThat(tokens()).last().asString().startsWith("2 hasta");
        points("2026-11-21", "11");
        points("2026-11-21", "3");
        points("2026-11-21", "11");
        assertThat(tokens()).last().asString().startsWith("8 hasta");
    }

    @Test
    void in30_in32_days_before_the_start_future_days_and_invalid_messages_give_nothing() {
        points("2026-11-20", "5");
        points("2026-11-22", "5");
        points("2026-11-21", "-1");
        points("2026-11-21", "\"muchos\"");
        points("21/11/2026", "4");
        center.forApp(manifest("jira")).send("inventory", "effort-points", "{\"date\":\"2026-11-21\",\"points\":4}");
        center.forApp(manifest("gestask")).send("inventory", "chests-to-tokens",
                "{\"startedOn\":\"2026-11-01\",\"days\":[{\"date\":\"2026-11-10\",\"earned\":4,\"unopened\":4}]}");
        assertThat(tokens()).containsExactly("0");
        assertThat(center.forApp(manifest("inventory")).pending()).isEmpty();

        // IN-30: la fecha de inicio es la del primer arranque, también después de reiniciar.
        at("2026-12-01T09:00");
        restart();
        points("2026-11-25", "2");
        assertThat(tokens()).containsExactly("2");
    }

    @Test
    void in34_old_chests_are_converted_only_once_and_invalid_ones_change_nothing() {
        String days = "{\"startedOn\":\"2026-11-01\",\"days\":[{\"date\":\"2026-11-10\",\"earned\":4,\"unopened\":%s}]}";
        for (String content : List.of("{}", "{\"startedOn\":\"2026-11-01\"}", days.formatted("5"), days.formatted("-1"),
                days.replace("2026-11-10", "ayer").formatted("1"))) {
            center.forApp(manifest("lootboxes")).send("inventory", "chests-to-tokens", content);
        }
        assertThat(tokens()).containsExactly("0");

        center.forApp(manifest("lootboxes")).send("inventory", "chests-to-tokens", days.formatted("3"));
        center.forApp(manifest("lootboxes")).send("inventory", "chests-to-tokens", days.formatted("3"));
        assertThat(tokens()).containsExactly("3");
        points("2026-11-10", "4");
        assertThat(tokens()).containsExactly("3");
    }

    // --- Tienda ---

    private HttpResponse<String> buy(String product, String quantity) {
        return api.post(SHOP + "/" + product + "/buy", "{\"quantity\":" + quantity + "}");
    }

    private static void assertError(HttpResponse<String> r, int status, String code) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(TestApi.json(r).get("code").asText()).isEqualTo(code);
    }

    /** Un producto de la Tienda. */
    private JsonNode offer(String id) {
        for (JsonNode p : TestApi.json(api.get(SHOP)).get("products")) {
            if (p.get("id").asText().equals(id)) {
                return p;
            }
        }
        throw new AssertionError("No está " + id);
    }

    private void giveTokens(int count) {
        points("2026-11-21", String.valueOf(count));
        at("2026-11-22T08:00");
        assertThat(tokens()).containsExactly(String.valueOf(count));
    }

    private void giveBalls(String id, String name, String rarity, int count) {
        chest("balls-" + id, Collections.nCopies(count, item(id, name, rarity)).toArray(String[]::new));
    }

    private List<String> chests() {
        List<String> out = new ArrayList<>();
        TestApi.json(api.get(ITEMS)).get("chests").forEach(c -> out.add(c.get("name").asText() + " ×" + c.get("count").asInt()));
        return out;
    }

    /** Los cofres que le llegaron a «Lootboxes»: tipo e identificador. */
    private List<JsonNode> sentChests() {
        List<JsonNode> out = new ArrayList<>();
        for (Message m : center.forApp(manifest("lootboxes")).pending()) {
            assertThat(m.sender()).isEqualTo("inventory");
            assertThat(m.type()).isEqualTo("chests-bought");
            try {
                new ObjectMapper().readTree(m.content()).get("chests").forEach(out::add);
            } catch (JsonProcessingException e) {
                throw new AssertionError(e);
            }
        }
        return out;
    }

    @Test
    void in41_the_products_and_their_prices() {
        List<String> products = new ArrayList<>();
        for (JsonNode p : TestApi.json(api.get(SHOP)).get("products")) {
            JsonNode price = p.get("price");
            products.add(p.get("id").asText() + " | " + p.get("name").asText() + " | " + price.get("count").asInt() + " "
                    + price.get("name").asText() + " (" + price.get("id").asText() + ")");
        }
        assertThat(products).containsExactly(
                "basic | Cofre de orbes | 1 Token (token)",
                "pokemon | Cofre de Pokémon (1.ª generación) | 1 Token (token)",
                "special-common | Cofre especial común | 5 Poké Ball (ball-poke)",
                "special-uncommon | Cofre especial poco común | 5 Super Ball (ball-super)",
                "special-rare | Cofre especial raro | 5 Ultra Ball (ball-ultra)",
                "special-epic | Cofre especial épico | 5 Lujo Ball (ball-luxury)",
                "special-legendary | Cofre especial legendario | 5 Master Ball (ball-master)",
                "ball-super | Super Ball | 3 Poké Ball (ball-poke)",
                "ball-ultra | Ultra Ball | 3 Super Ball (ball-super)",
                "ball-luxury | Lujo Ball | 3 Ultra Ball (ball-ultra)",
                "ball-master | Master Ball | 3 Lujo Ball (ball-luxury)");
    }

    @Test
    void in40_in43_tokens_buy_chests_that_stay_in_the_inventory_and_go_to_lootboxes() {
        giveTokens(6);
        HttpResponse<String> r = buy("pokemon", "2");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(TestApi.json(r).get("tokens").asInt()).isEqualTo(4);
        assertThat(buy("basic", "1").statusCode()).isEqualTo(200);

        assertThat(tokens()).containsExactly("3");
        assertThat(offer("basic").get("max").asInt()).isEqualTo(3);
        // IN-10: en el orden de la tabla de productos.
        assertThat(chests()).containsExactly("Cofre de orbes ×1", "Cofre de Pokémon (1.ª generación) ×2");
        List<JsonNode> sent = sentChests();
        assertThat(sent).extracting(c -> c.get("kind").asText()).containsExactly("pokemon", "pokemon", "basic");
        Set<String> ids = new HashSet<>();
        sent.forEach(c -> ids.add(c.get("id").asText()));
        assertThat(ids).hasSize(3);

        // IN-01: al llegar lo que dio uno, deja de estar sin abrir.
        chest(sent.get(0).get("id").asText(), item("orb-white", "Orbe blanco", "common"));
        assertThat(chests()).containsExactly("Cofre de orbes ×1", "Cofre de Pokémon (1.ª generación) ×1");
    }

    @Test
    void in40_a_purchase_that_is_not_possible_changes_nothing() {
        giveTokens(2);
        assertError(buy("gold", "1"), 404, "product_not_found");
        for (String quantity : List.of("0", "-1", "1.5", "\"2\"", "null", "99999999999")) {
            assertError(buy("basic", quantity), 400, "invalid_quantity");
        }
        assertError(api.post(SHOP + "/basic/buy", "no es json"), 400, "invalid_quantity");
        // Los bloqueados de hoy no se pueden gastar.
        points("2026-11-22", "8");
        assertError(buy("basic", "3"), 409, "not_enough");
        assertError(buy("ball-super", "1"), 409, "not_enough");

        assertThat(tokens()).containsExactly("2", "8 hasta 2026-11-23T07:00:00Z");
        assertThat(chests()).isEmpty();
        assertThat(sentChests()).isEmpty();
    }

    @Test
    void in43_the_chests_that_could_not_be_sent_are_sent_later_in_batches_and_only_once() {
        center.forApp(manifest("lootboxes")).send("inventory", "chests-to-tokens",
                "{\"startedOn\":\"2026-11-01\",\"days\":[{\"date\":\"2026-11-10\",\"earned\":1200,\"unopened\":1200}]}");
        lootboxesDown.set(true);
        assertThat(buy("basic", "1200").statusCode()).isEqualTo(200);
        assertThat(sentChests()).isEmpty();
        assertThat(chests()).containsExactly("Cofre de orbes ×1200");

        lootboxesDown.set(false);
        restart();
        tokens();
        assertThat(center.forApp(manifest("lootboxes")).pending()).hasSize(3);
        assertThat(sentChests()).hasSize(1200);
    }

    @Test
    void in44_three_balls_are_exchanged_for_one_of_the_next_rarity() {
        giveBalls("ball-luxury", "Lujo Ball", "epic", 7);
        assertThat(offer("ball-master").get("max").asInt()).isEqualTo(2);
        assertThat(buy("ball-master", "2").statusCode()).isEqualTo(200);
        assertThat(items()).containsExactly("ball-master legendary ×2", "ball-luxury epic ×1");
        assertError(buy("ball-master", "1"), 409, "not_enough");
    }

    @Test
    void in10_an_item_that_runs_out_disappears() {
        giveBalls("ball-poke", "Poké Ball", "common", 3);
        assertThat(buy("ball-super", "1").statusCode()).isEqualTo(200);
        assertThat(items()).containsExactly("ball-super uncommon ×1");
    }

    @Test
    void in42_special_chests_are_limited_to_the_pokemon_that_are_missing() {
        giveBalls("ball-ultra", "Ultra Ball", "rare", 20);
        assertThat(offer("special-rare").get("blocked").asText()).isEqualTo("pokedex_missing");
        assertError(buy("special-rare", "1"), 409, "pokedex_missing");

        pokedex(entry(1, "Primera", "rare"), entry(2, "Segunda", "rare"), entry(3, "Tercera", "rare"), entry(4, "Otra", "epic"));
        chest("c1", pokemon(1));
        JsonNode offer = offer("special-rare");
        assertThat(offer.get("missing").asInt()).isEqualTo(2);
        assertThat(offer.get("max").asInt()).isEqualTo(2);
        assertThat(offer.get("blocked").isNull()).isTrue();
        assertError(buy("special-rare", "3"), 409, "none_missing");
        assertThat(items()).containsExactly("ball-ultra rare ×20");

        // Uno sin abrir cuenta como conseguido.
        assertThat(buy("special-rare", "1").statusCode()).isEqualTo(200);
        assertThat(offer("special-rare").get("max").asInt()).isEqualTo(1);
        assertThat(buy("special-rare", "1").statusCode()).isEqualTo(200);
        assertThat(offer("special-rare").get("blocked").asText()).isEqualTo("covered");
        assertThat(items()).containsExactly("ball-ultra rare ×10");
        assertThat(chests()).containsExactly("Cofre especial raro ×2");

        // Al salir todos ya no se puede comprar, aunque queden balls.
        List<JsonNode> sent = sentChests();
        chest(sent.get(0).get("id").asText(), pokemon(2));
        chest(sent.get(1).get("id").asText(), pokemon(3));
        assertThat(offer("special-rare").get("blocked").asText()).isEqualTo("complete");
        assertError(buy("special-rare", "1"), 409, "none_missing");
        // Sin balls suficientes, lo primero que falta son las balls.
        assertError(buy("special-epic", "1"), 409, "not_enough");
    }
}
