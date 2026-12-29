package dev.cajonsastre.apps.lootboxes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.ShellDatabase;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.apps.inventory.InventoryApp;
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

import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «Lootboxes» por su API, con el buzón real, un reloj que se mueve y una PokéAPI simulada: LB-07 a LB-15 y LB-30 a
 * LB-40. Los cofres se compran y lo que dan llega en un «Inventario» real (IN-01, IN-06, IN-07, IN-31 a IN-34, IN-43).
 * Datos inventados.
 */
class LootboxesAppTest {

    private static final String BASE = "/api/apps/lootboxes";
    private static final String SHOP = "/api/apps/inventory/shop";
    private static final ZoneId ZONE = ZoneId.of("Europe/Madrid");
    private static final AppManifest GESTASK = new AppManifest("gestask", "Gestask", "Prueba", "app", AppColor.GOLD,
            AppCategory.PRODUCTIVITY, List.of(), false);
    private static final Set<String> ITEMS = Set.of("orb-white", "orb-green", "orb-blue", "orb-purple", "orb-gold");
    private static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic", "legendary");

    /** Un reloj que las pruebas mueven. */
    static final class MovingClock extends Clock {
        volatile Instant now;

        MovingClock(Instant now) {
            this.now = now;
        }

        void set(String local) {
            now = LocalDateTime.parse(local).atZone(ZONE).toInstant();
        }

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
    }

    @TempDir
    Path dir;
    final MovingClock clock = new MovingClock(LocalDateTime.parse("2026-11-20T10:00").atZone(ZONE).toInstant());
    final AtomicBoolean inventoryDown = new AtomicBoolean();
    final FakePokeApi pokeApi = new FakePokeApi();
    final ScriptedRandom random = new ScriptedRandom();
    final List<String> notified = new CopyOnWriteArrayList<>();
    final List<String> consoles = new CopyOnWriteArrayList<>();
    /** La carpeta de datos, dentro de dir. */
    String root = "data";
    Store shell;
    MessageCenter center;
    AppRegistry registry;
    TestApi api;

    @BeforeEach
    void start() {
        shell = ShellDatabase.open(dir.resolve("cajonsastre.db"), dir.resolve("backups"));
        center = new MessageCenter(shell, clock, Set.of("gestask", "lootboxes", "inventory")::contains);
        startApps();
    }

    private void startApps() {
        AppPaths paths = new AppPaths(dir.resolve(root), dir.resolve("config"), dir.resolve(root + "/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new LootboxesApp(random, pokeApi), new InventoryApp(ZONE))),
                paths, clock, manifest -> (title, text, kind, path) -> notified.add(title),
                manifest -> name -> {
                    consoles.add(name);
                    return null;
                },
                manifest -> manifest.id().equals("lootboxes") ? guarded(center.forApp(manifest)) : center.forApp(manifest));
        api = TestApi.start(List.of(registry));
    }

    private void restart() {
        api.close();
        registry.close();
        startApps();
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
        shell.close();
    }

    /** El buzón de «Lootboxes», que no puede enviar a «Inventario» mientras inventoryDown sea true. */
    private Messages guarded(Messages real) {
        return new Messages() {
            @Override
            public void send(String recipient, String type, String content) {
                if (inventoryDown.get()) {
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

    // --- Ayudas ---

    /** Los PE de un día, como los envía «Gestask» (GT-120). */
    private void points(String date, String points) {
        center.forApp(GESTASK).send("inventory", "effort-points", "{\"date\":\"" + date + "\",\"points\":" + points + "}");
    }

    private Messages asInventory() {
        return center.forApp(registry.find("inventory").orElseThrow().manifest());
    }

    /** Deja cofres sin abrir, como si llegaran de la Tienda; sus identificadores son tipo-1, tipo-2… */
    private List<String> give(String kind, int count) {
        List<String> ids = new ArrayList<>();
        List<String> json = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add(kind + "-" + i);
            json.add("{\"id\":\"" + kind + "-" + i + "\",\"kind\":\"" + kind + "\"}");
        }
        asInventory().send("lootboxes", "chests-bought", "{\"chests\":[" + String.join(",", json) + "]}");
        assertThat(chests()).containsAll(ids);
        return ids;
    }

    private List<String> chests() {
        return chests("id");
    }

    private List<String> chests(String field) {
        HttpResponse<String> r = api.get(BASE + "/chests");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        List<String> out = new ArrayList<>();
        TestApi.json(r).get("chests").forEach(c -> out.add(c.get(field).asText()));
        return out;
    }

    private HttpResponse<String> open(String id) {
        return api.post(BASE + "/chests/" + id + "/open", "");
    }

    private HttpResponse<String> openAll(String kind) {
        return api.post(BASE + "/chests/open-all", "{\"kind\":\"" + kind + "\"}");
    }

    private void buy(String product, int quantity) {
        HttpResponse<String> r = api.post(SHOP + "/" + product + "/buy", "{\"quantity\":" + quantity + "}");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    private int tokens() {
        return TestApi.json(api.get(SHOP)).get("tokens").asInt();
    }

    private Store store(String app) {
        return registry.find(app).orElseThrow().store();
    }

    /** Marca como conseguidos los Pokémon de una rareza menos los que se digan, sin pasarlos a «Inventario». */
    private void winAllBut(String rarity, Integer... missing) {
        List<Integer> left = List.of(missing);
        store("lootboxes").write(s -> {
            LootMapper m = s.getMapper(LootMapper.class);
            m.insertChest("won-" + rarity, "pokemon");
            m.markOpened("won-" + rarity, "2026-11-19T09:00:00Z");
            int position = 0;
            for (int number : PokemonTable.BY_RARITY.get(rarity)) {
                if (!left.contains(number)) {
                    m.insertReward("won-" + rarity, ++position, PokemonTable.itemId(number));
                }
            }
            m.markDelivered("won-" + rarity);
            return null;
        });
    }

    private static void assertError(HttpResponse<String> r, int status, String code) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(TestApi.json(r).get("code").asText()).isEqualTo(code);
    }

    private int inventoryTotal() {
        int total = 0;
        for (JsonNode item : TestApi.json(api.get("/api/apps/inventory/items")).get("items")) {
            total += item.get("count").asInt();
        }
        return total;
    }

    // --- Cofres comprados ---

    @Test
    void lb07_in43_bought_chests_arrive_and_what_they_give_returns_to_the_inventory() {
        points("2026-11-20", "5.5");
        assertThat(tokens()).isZero();
        clock.set("2026-11-21T08:00");
        assertThat(tokens()).isEqualTo(5);

        buy("basic", 3);
        assertThat(tokens()).isEqualTo(2);
        assertThat(chests("kind")).containsExactly("basic", "basic", "basic");
        assertThat(inventoryChests()).containsExactly("basic ×3");

        JsonNode opened = TestApi.json(openAll("basic")).get("opened");
        int items = 0;
        for (JsonNode o : opened) {
            items += o.get("items").size();
        }
        assertThat(opened).hasSize(3);
        assertThat(items).isBetween(3, 9);
        assertThat(inventoryTotal()).isEqualTo(items);
        // IN-01: los abiertos ya no están en el inventario.
        assertThat(inventoryChests()).isEmpty();
        assertThat(chests()).isEmpty();
    }

    private List<String> inventoryChests() {
        List<String> out = new ArrayList<>();
        TestApi.json(api.get("/api/apps/inventory/items")).get("chests")
                .forEach(c -> out.add(c.get("kind").asText() + " ×" + c.get("count").asInt()));
        return out;
    }

    @Test
    void lb07_a_known_chest_is_ignored_even_if_it_was_opened() {
        give("basic", 2);
        assertThat(open("basic-1").statusCode()).isEqualTo(200);
        give2("basic-1", "basic-2", "basic-3");
        assertThat(chests()).containsExactly("basic-2", "basic-3");
    }

    private void give2(String... ids) {
        for (String id : ids) {
            asInventory().send("lootboxes", "chests-bought", "{\"chests\":[{\"id\":\"" + id + "\",\"kind\":\"basic\"}]}");
        }
    }

    @Test
    void lb07_messages_are_read_at_start() {
        give2("one", "two");
        restart();
        assertThat(store("lootboxes").<List<LootMapper.Chest>>read(s -> s.getMapper(LootMapper.class).unopened())).hasSize(2);
    }

    @Test
    void lb08_invalid_messages_are_discarded_whole_and_confirmed() {
        String good = "{\"id\":\"good\",\"kind\":\"basic\"}";
        for (String content : List.of("{}", "{\"chests\":{}}", "{\"chests\":[" + good + ",{\"kind\":\"basic\"}]}",
                "{\"chests\":[" + good + ",{\"id\":\"x\",\"kind\":\"gold\"}]}", "{\"chests\":[" + good + ",{\"id\":\"x\"}]}")) {
            asInventory().send("lootboxes", "chests-bought", content);
        }
        asInventory().send("lootboxes", "other-type", "{\"chests\":[" + good + "]}");
        center.forApp(GESTASK).send("lootboxes", "chests-bought", "{\"chests\":[" + good + "]}");

        assertThat(chests()).isEmpty();
        assertThat(center.forApp(registry.find("lootboxes").orElseThrow().manifest()).pending()).isEmpty();
    }

    // --- Apertura ---

    @Test
    void lb10_lb13_an_orb_chest_gives_one_to_three_orbs_and_only_once() {
        String id = give("basic", 1).get(0);

        HttpResponse<String> r = open(id);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode opened = TestApi.json(r);
        assertThat(opened.get("chest").asText()).isEqualTo(id);
        assertThat(opened.get("items").size()).isBetween(1, 3);
        opened.get("items").forEach(item -> {
            assertThat(item.get("id").asText()).isIn(ITEMS);
            assertThat(item.get("name").asText()).startsWith("Orbe ");
            assertThat(item.get("rarity").asText()).isIn(RARITIES);
        });

        assertThat(chests()).isEmpty();
        assertError(open(id), 409, "chest_opened");
        assertError(open("no-existe"), 404, "chest_not_found");
    }

    @Test
    void lb11_open_all_opens_only_the_chests_of_that_kind_from_the_oldest() {
        download();
        List<String> basic = give("basic", 3);
        List<String> pokemon = give("pokemon", 2);

        JsonNode r = TestApi.json(openAll("basic"));
        assertThat(r.get("opened")).extracting(o -> o.get("chest").asText()).containsExactlyElementsOf(basic);
        assertThat(chests()).containsExactlyElementsOf(pokemon);
        assertThat(TestApi.json(openAll("basic")).get("opened")).isEmpty();
    }

    @Test
    void lb11_the_kind_is_required_and_an_invalid_one_opens_nothing() {
        String id = give("basic", 1).get(0);
        for (String body : List.of("", "{}", "{\"kind\":\"gold\"}", "[]", "no es json")) {
            assertError(api.post(BASE + "/chests/open-all", body), 400, "invalid_kind");
        }
        assertThat(chests()).containsExactly(id);
    }

    @Test
    void in35_neither_tokens_nor_chests_are_announced() {
        points("2026-11-20", "8");
        tokens();
        clock.set("2026-11-21T08:00");
        buy("basic", 8);
        openAll("basic");
        assertThat(notified).isEmpty();
        assertThat(consoles).isEmpty();
    }

    // --- Entrega a «Inventario» ---

    @Test
    void lb15_a_failed_delivery_is_retried_and_opening_does_not_fail() {
        List<String> ids = give("basic", 2);
        inventoryDown.set(true);

        HttpResponse<String> first = open(ids.get(0));
        assertThat(first.statusCode()).isEqualTo(200);
        int firstItems = TestApi.json(first).get("items").size();
        assertThat(inventoryTotal()).isZero();

        inventoryDown.set(false);
        chests();
        assertThat(inventoryTotal()).isEqualTo(firstItems);

        // Reenviar no duplica nada en el inventario (IN-02).
        restart();
        chests();
        assertThat(inventoryTotal()).isEqualTo(firstItems);
    }

    // --- Cofre de Pokémon ---

    private void download() {
        HttpResponse<String> r = api.post(BASE + "/pokedex/download", "");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    private boolean pokedexReady() {
        return TestApi.json(api.get(BASE + "/chests")).get("pokedex").asBoolean();
    }

    private JsonNode items(String id) {
        HttpResponse<String> r = open(id);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r).get("items");
    }

    private static List<String> idsOf(JsonNode items) {
        List<String> ids = new ArrayList<>();
        items.forEach(i -> ids.add(i.get("id").asText()));
        return ids;
    }

    private JsonNode inventoryPokedex() {
        return TestApi.json(api.get("/api/apps/inventory/pokedex")).get("entries");
    }

    private List<Integer> caught() {
        List<Integer> numbers = new ArrayList<>();
        inventoryPokedex().forEach(e -> {
            if (!e.get("caught").isNull()) {
                numbers.add(e.get("number").asInt());
            }
        });
        return numbers;
    }

    @Test
    void lb34_lb36_the_pokedex_is_downloaded_once_from_the_two_servers_and_only_on_request() {
        give("pokemon", 1);
        assertThat(pokedexReady()).isFalse();
        assertThat(pokeApi.requests).isEmpty();

        download();
        assertThat(pokedexReady()).isTrue();
        assertThat(pokeApi.requests).hasSize(152);
        assertThat(pokeApi.requests.get(0)).isEqualTo(URI.create("https://graphql.pokeapi.co/v1beta2"));
        assertThat(pokeApi.requests.subList(1, 152)).allSatisfy(uri -> assertThat(uri.toString())
                .matches("https://raw\\.githubusercontent\\.com/PokeAPI/sprites/master/sprites/pokemon/\\d+\\.png"));
        assertThat(pokeApi.queries.get(0)).contains("\\\"es\\\"").contains("lets-go-pikachu").contains("_lte: 151");

        assertThat(pokeApi.mostAtOnce.get()).isBetween(2, 6);
        // LB-34: cada uno con sus datos, aunque los sprites lleguen en otro orden.
        assertThat(inventoryPokedex()).extracting(e -> e.get("number").asInt()).isSorted().hasSize(151);

        // LB-36: ni al repetir ni al reiniciar se vuelve a conectar.
        download();
        restart();
        assertThat(pokedexReady()).isTrue();
        download();
        assertThat(pokeApi.requests).hasSize(152);
    }

    @Test
    void lb35_a_failed_download_saves_nothing_and_can_be_repeated() {
        pokeApi.offline = true;
        assertError(api.post(BASE + "/pokedex/download", ""), 502, "pokeapi_unreachable");
        pokeApi.offline = false;

        // La conexión se corta en el último sprite.
        pokeApi.failingSprite = 151;
        assertError(api.post(BASE + "/pokedex/download", ""), 502, "pokeapi_unreachable");
        assertThat(pokedexReady()).isFalse();
        assertThat(inventoryPokedex()).isEmpty();

        // Una redirección, algo que no es un PNG y una imagen demasiado grande.
        byte[] huge = Arrays.copyOf(FakePokeApi.PNG, PokeApi.MAX_SPRITE + 1);
        for (Transport.Reply reply : List.of(FakePokeApi.text(302, ""), FakePokeApi.text(200, "<html></html>"),
                new Transport.Reply(200, huge), new Transport.Reply(404, FakePokeApi.PNG))) {
            pokeApi.spriteReply = reply;
            assertError(api.post(BASE + "/pokedex/download", ""), 502, "pokeapi_error");
        }
        pokeApi.failingSprite = 0;

        for (Transport.Reply reply : List.of(FakePokeApi.text(500, "{}"), FakePokeApi.text(301, ""),
                FakePokeApi.text(200, "no es json"), FakePokeApi.text(200, "{\"errors\":[]}"))) {
            pokeApi.dataReply = reply;
            assertError(api.post(BASE + "/pokedex/download", ""), 502, "pokeapi_error");
        }
        pokeApi.dataReply = null;
        assertThat(pokedexReady()).isFalse();

        download();
        assertThat(pokedexReady()).isTrue();
    }

    @Test
    void lb35_incomplete_data_is_an_error() {
        List<Consumer<ArrayNode>> edits = List.of(
                list -> list.remove(150),
                list -> ((ObjectNode) list.get(24)).putArray("pokemonspeciesnames"),
                list -> ((ObjectNode) list.get(24)).putArray("pokemonspeciesflavortexts"),
                list -> ((ObjectNode) list.get(24).get("pokemons").get(0)).putArray("pokemontypes"),
                list -> ((ObjectNode) list.get(24).get("pokemons").get(0)).putNull("weight"),
                list -> ((ObjectNode) list.get(24)).put("id", 26));
        for (Consumer<ArrayNode> edit : edits) {
            pokeApi.edit = edit;
            assertError(api.post(BASE + "/pokedex/download", ""), 502, "pokeapi_error");
        }
        assertThat(pokedexReady()).isFalse();
    }

    @Test
    void lb37_without_the_pokedex_only_orb_chests_open() {
        String basic = give("basic", 1).get(0);
        for (String kind : List.of("pokemon", "special-rare")) {
            String id = give(kind, 1).get(0);
            assertError(open(id), 409, "pokedex_missing");
            assertError(openAll(kind), 409, "pokedex_missing");
        }
        assertThat(chests()).containsExactly(basic, "pokemon-1", "special-rare-1");
        assertThat(open(basic).statusCode()).isEqualTo(200);
    }

    @Test
    void lb30_lb32_a_pokemon_chest_gives_pokemon_of_the_rolled_rarity() {
        String id = give("pokemon", 1).get(0);
        download();
        random.chest(ScriptedRandom.COMMON, 10, ScriptedRandom.RARE, 0, ScriptedRandom.LEGENDARY, 4);

        JsonNode items = items(id);
        // El 25 es el undécimo de los comunes; el 1, el primero de los raros; el 151, el último legendario.
        assertThat(idsOf(items)).containsExactly("pokemon-025", "pokemon-001", "pokemon-151");
        JsonNode first = items.get(0);
        assertThat(first.get("name").asText()).isEqualTo(FakePokeApi.name(25));
        assertThat(first.get("rarity").asText()).isEqualTo("common");
        assertThat(first.get("number").asInt()).isEqualTo(25);
        assertThat(first.get("sprite").asText()).startsWith("data:image/png;base64,iVBORw0KGgo");
        assertThat(first.has("duplicateOf")).isFalse();
        assertThat(items.get(2).get("rarity").asText()).isEqualTo("legendary");
        assertError(open(id), 409, "chest_opened");
    }

    @Test
    void lb33_a_repeated_pokemon_becomes_the_orb_or_the_ball_of_its_rarity() {
        List<String> ids = give("pokemon", 3);
        download();

        // Repetido dentro del mismo cofre; la última tirada elige el orbe.
        random.chest(ScriptedRandom.RARE, 0, ScriptedRandom.RARE, 0);
        random.then(ScriptedRandom.ORB);
        JsonNode items = items(ids.get(0));
        assertThat(idsOf(items)).containsExactly("pokemon-001", "orb-blue");
        assertThat(items.get(1).get("name").asText()).isEqualTo("Orbe azul");
        assertThat(items.get(1).get("duplicateOf").asText()).isEqualTo(FakePokeApi.name(1));
        assertThat(items.get(1).has("sprite")).isFalse();

        // Repetido de un cofre anterior, también tras reiniciar; ahora, la ball.
        restart();
        random.chest(ScriptedRandom.RARE, 0);
        random.then(ScriptedRandom.BALL);
        JsonNode ball = items(ids.get(1));
        assertThat(idsOf(ball)).containsExactly("ball-ultra");
        assertThat(ball.get(0).get("name").asText()).isEqualTo("Ultra Ball");
        assertThat(ball.get(0).get("rarity").asText()).isEqualTo("rare");
        assertThat(ball.get(0).get("duplicateOf").asText()).isEqualTo(FakePokeApi.name(1));

        // LB-14: los dos llegan al inventario como objetos.
        assertThat(inventoryItems()).containsExactly("orb-blue ×1", "ball-ultra ×1");

        // Un cofre de orbes no se ve afectado.
        JsonNode basic = items(give("basic", 1).get(0));
        assertThat(ITEMS).containsAll(idsOf(basic));
        basic.forEach(i -> assertThat(i.has("duplicateOf")).isFalse());
    }

    private List<String> inventoryItems() {
        List<String> out = new ArrayList<>();
        TestApi.json(api.get("/api/apps/inventory/items")).get("items")
                .forEach(i -> out.add(i.get("id").asText() + " ×" + i.get("count").asInt()));
        return out;
    }

    @Test
    void lb33_half_of_the_repeated_give_a_ball() {
        download();
        RARITIES.forEach(this::winAllBut);
        give("pokemon", 400);

        JsonNode opened = TestApi.json(openAll("pokemon")).get("opened");
        int balls = 0;
        int all = 0;
        for (JsonNode o : opened) {
            for (JsonNode item : o.get("items")) {
                all++;
                balls += item.get("id").asText().startsWith("ball-") ? 1 : 0;
                assertThat(item.has("duplicateOf")).isTrue();
            }
        }
        assertThat(all).isGreaterThan(600);
        assertThat(balls / (double) all).isBetween(0.4, 0.6);
    }

    @Test
    void lb11_lb33_open_all_detects_repeated_pokemon_between_chests() {
        give("pokemon", 2);
        download();
        random.chest(ScriptedRandom.LEGENDARY, 3);
        // Dos legendarios: el 150, repetido, que da el orbe, y el 144.
        random.then(1, ScriptedRandom.LEGENDARY, ScriptedRandom.LEGENDARY, 3, ScriptedRandom.ORB, 0);

        JsonNode opened = TestApi.json(openAll("pokemon")).get("opened");
        assertThat(idsOf(opened.get(0).get("items"))).containsExactly("pokemon-150");
        assertThat(idsOf(opened.get(1).get("items"))).containsExactly("orb-gold", "pokemon-144");
        assertThat(caught()).containsExactly(144, 150);
    }

    // --- Cofres especiales ---

    @Test
    void lb39_a_special_chest_gives_a_missing_pokemon_of_its_rarity() {
        download();
        winAllBut("epic", 6, 149);
        give("special-epic", 2);

        JsonNode opened = TestApi.json(openAll("special-epic")).get("opened");
        List<String> given = new ArrayList<>();
        opened.forEach(o -> given.addAll(idsOf(o.get("items"))));
        assertThat(given).containsExactlyInAnyOrder("pokemon-006", "pokemon-149");
        assertThat(caught()).containsExactly(6, 149);
        assertThat(inventoryTotal()).isZero();
    }

    @Test
    void lb40_a_special_chest_with_nothing_missing_returns_its_balls() {
        download();
        winAllBut("legendary", 150);
        List<String> ids = give("special-legendary", 2);

        assertThat(idsOf(items(ids.get(0)))).containsExactly("pokemon-150");
        JsonNode refund = items(ids.get(1));
        assertThat(idsOf(refund)).hasSize(5).containsOnly("ball-master");
        assertThat(refund.get(0).has("duplicateOf")).isFalse();
        assertThat(inventoryItems()).containsExactly("ball-master ×5");
    }

    @Test
    void lb39_in42_five_balls_buy_a_special_chest_that_gives_a_missing_pokemon() {
        download();
        // El inventario conoce los que faltan por lo que llega de los cofres: aquí, ninguno conseguido.
        center.forApp(registry.find("lootboxes").orElseThrow().manifest()).send("inventory", "chest-rewards",
                "{\"chest\":\"c\",\"items\":[" + String.join(",", Collections.nCopies(5,
                        "{\"id\":\"ball-master\",\"name\":\"Master Ball\",\"rarity\":\"legendary\"}")) + "]}");
        buy("special-legendary", 1);
        assertThat(inventoryItems()).isEmpty();
        assertThat(inventoryChests()).containsExactly("special-legendary ×1");

        JsonNode items = items(chests().get(0));
        assertThat(items).hasSize(1);
        assertThat(caught()).hasSize(1).isSubsetOf(144, 145, 146, 150, 151);
        assertThat(inventoryChests()).isEmpty();
    }

    @Test
    void lb14_lb38_the_pokedex_and_the_pokemon_reach_the_inventory() {
        String id = give("pokemon", 1).get(0);
        download();
        JsonNode entries = inventoryPokedex();
        assertThat(entries).hasSize(151);
        assertThat(caught()).isEmpty();

        random.chest(ScriptedRandom.COMMON, 10, ScriptedRandom.COMMON, 10);
        items(id);
        assertThat(caught()).containsExactly(25);
        JsonNode caught = inventoryPokedex().get(24).get("caught");
        assertThat(caught.get("name").asText()).isEqualTo(FakePokeApi.name(25));
        assertThat(caught.get("genus").asText()).isEqualTo("Criatura inventada");
        // LB-34: el salto de línea es un espacio.
        assertThat(caught.get("description").asText()).isEqualTo("Vive en las pruebas del número 25.");
        assertThat(caught.get("types")).extracting(JsonNode::asText).containsExactly("Papel", "Tinta");
        assertThat(caught.get("height").asInt()).isEqualTo(25);
        assertThat(caught.get("weight").asInt()).isEqualTo(250);
        assertThat(caught.get("rarity").asText()).isEqualTo("common");
        // IN-07: el Pokémon no cuenta como objeto; lo que da el repetido, sí.
        assertThat(inventoryTotal()).isEqualTo(1);
    }

    @Test
    void lb38_a_failed_delivery_of_the_pokedex_is_retried_and_the_download_does_not_fail() {
        String id = give("pokemon", 1).get(0);
        inventoryDown.set(true);
        download();
        random.chest(ScriptedRandom.COMMON, 10);
        items(id);
        assertThat(inventoryPokedex()).isEmpty();

        inventoryDown.set(false);
        chests();
        assertThat(inventoryPokedex()).hasSize(151);
        assertThat(caught()).containsExactly(25);
    }

    @Test
    void lb38_large_sprites_are_sent_in_messages_that_fit() {
        pokeApi.sprite = Arrays.copyOf(FakePokeApi.PNG, PokeApi.MAX_SPRITE);
        download();
        assertThat(inventoryPokedex()).hasSize(151);
    }

    // --- Paso a tokens ---

    /**
     * LB-09: arranca con bases del esquema anterior: el 18, 5 cofres, 2 ya abiertos; el 19, 2 sin abrir; hoy, día 20, 4
     * bloqueados. «Gestask» dejó además PE sin leer para «Lootboxes».
     */
    private void startFromChests() throws SQLException {
        api.close();
        registry.close();
        root = "old";
        oldBase("lootboxes", List.of("V001__initial", "V002__pokemon"),
                "INSERT INTO meta VALUES ('started_on', '2026-11-01')",
                "INSERT INTO day_points VALUES ('2026-11-18', 5.5, 5), ('2026-11-19', 2, 2), ('2026-11-20', 4, 4)",
                "INSERT INTO chest (id, earned_on, seq, opened_at, delivered) VALUES "
                        + "('a1', '2026-11-18', 1, '2026-11-19T09:00:00Z', 1), ('a2', '2026-11-18', 2, '2026-11-19T09:05:00Z', 1), "
                        + "('a3', '2026-11-18', 3, NULL, 0), ('a4', '2026-11-18', 4, NULL, 0), ('a5', '2026-11-18', 5, NULL, 0), "
                        + "('b1', '2026-11-19', 1, NULL, 0), ('b2', '2026-11-19', 2, NULL, 0), "
                        + "('c1', '2026-11-20', 1, NULL, 0), ('c2', '2026-11-20', 2, NULL, 0), "
                        + "('c3', '2026-11-20', 3, NULL, 0), ('c4', '2026-11-20', 4, NULL, 0)",
                "INSERT INTO reward VALUES ('a1', 1, 'orb-gold'), ('a2', 1, 'pokemon-150'), ('a2', 2, 'orb-white')");
        oldBase("inventory", List.of("V001__initial", "V002__pokedex"),
                "INSERT INTO item VALUES ('orb-gold', 'Orbe dorado', 'legendary', 1, '2026-11-19T09:00:00Z', '2026-11-19T09:00:00Z')",
                "INSERT INTO received_chest VALUES ('a1', '2026-11-19T09:00:00Z'), ('a2', '2026-11-19T09:05:00Z')");
        for (String unread : List.of("{\"date\":\"2026-11-17\",\"points\":1}", "{\"date\":\"2026-11-20\",\"points\":6}")) {
            center.forApp(GESTASK).send("lootboxes", "effort-points", unread);
        }
    }

    private void oldBase(String app, List<String> migrations, String... inserts) throws SQLException {
        Path file = dir.resolve(root + "/apps/" + app + "/data.db");
        Store.open(file, app, migrations.stream().map(m -> "db/apps/" + app + "/" + m + ".sql").toList(), List.of(),
                dir.resolve("old-backups")).close();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement st = c.createStatement()) {
            for (String sql : inserts) {
                st.execute(sql);
            }
        }
    }

    private JsonNode tokenBalance() {
        return TestApi.json(api.get("/api/apps/inventory/items")).get("tokens");
    }

    private void assertConverted() {
        // Disponibles: 3 del 18, 2 del 19 y el del 17 que estaba sin leer. Hoy eran 4 y los PE sin leer dicen 6.
        JsonNode tokens = tokenBalance();
        assertThat(tokens.get("available").asInt()).isEqualTo(6);
        assertThat(tokens.get("locked")).hasSize(1);
        assertThat(tokens.get("locked").get(0).get("count").asInt()).isEqualTo(6);
        assertThat(tokens.get("locked").get(0).get("unlocksAt").asText()).isEqualTo("2026-11-21T07:00:00Z");
    }

    @Test
    void lb09_in34_the_unopened_chests_become_tokens_and_no_day_gives_them_again() throws SQLException {
        startFromChests();
        startApps();
        assertConverted();
        assertThat(chests()).isEmpty();
        assertThat(inventoryItems()).containsExactly("orb-gold ×1");

        // «Gestask» vuelve a enviar el mes, y la aplicación se reinicia.
        for (String day : List.of("2026-11-17:1", "2026-11-18:5.5", "2026-11-19:2", "2026-11-20:6", "2026-10-31:8")) {
            points(day.split(":")[0], day.split(":")[1]);
        }
        restart();
        assertConverted();

        // Un día en el que se cerraron más PE da solo los que faltan.
        points("2026-11-18", "7");
        assertThat(tokenBalance().get("available").asInt()).isEqualTo(8);
    }

    @Test
    void lb09_the_opened_chests_and_the_pokemon_that_came_out_are_kept() throws SQLException {
        startFromChests();
        startApps();
        assertError(open("a1"), 409, "chest_opened");
        assertError(open("a3"), 404, "chest_not_found");
        List<String> rewards = store("lootboxes").read(s -> s.getMapper(LootMapper.class).rewards("a2"));
        assertThat(rewards).containsExactly("pokemon-150", "orb-white");

        // LB-33: el 150 ya había salido.
        download();
        random.chest(ScriptedRandom.LEGENDARY, 3);
        random.then(ScriptedRandom.BALL);
        assertThat(idsOf(items(give("pokemon", 1).get(0)))).containsExactly("ball-master");
    }

    @Test
    void lb09_if_the_inventory_does_not_answer_the_old_chests_wait() throws SQLException {
        startFromChests();
        inventoryDown.set(true);
        startApps();
        assertThat(chests()).isEmpty();
        assertThat(tokenBalance().get("available").asInt()).isZero();

        inventoryDown.set(false);
        chests();
        assertConverted();
    }
}
