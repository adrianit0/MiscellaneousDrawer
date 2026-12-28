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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «Lootboxes» por su API, con el buzón real, un reloj que se mueve y una PokéAPI simulada: LB-01 a LB-15 y LB-30 a
 * LB-38. Lo que dan los cofres llega a un «Inventario» real (IN-01, IN-06, IN-07). Datos inventados.
 */
class LootboxesAppTest {

    private static final String BASE = "/api/apps/lootboxes";
    private static final String BASIC = "{\"kind\":\"basic\"}";
    private static final String POKEMON = "{\"kind\":\"pokemon\"}";
    private static final ZoneId ZONE = ZoneId.of("Europe/Madrid");
    private static final AppManifest GESTASK = new AppManifest("gestask", "Gestask", "Prueba", "app", AppColor.GOLD,
            AppCategory.PRODUCTIVITY, List.of(), false);
    private static final Set<String> ITEMS = Set.of("orb-white", "orb-green", "orb-blue", "orb-purple", "orb-gold");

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
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new LootboxesApp(ZONE, random, pokeApi), new InventoryApp())),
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

    private void points(String date, String points) {
        center.forApp(GESTASK).send("lootboxes", "effort-points", "{\"date\":\"" + date + "\",\"points\":" + points + "}");
    }

    private List<String> chests() {
        HttpResponse<String> r = api.get(BASE + "/chests");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        TestApi.json(r).get("chests").forEach(c -> ids.add(c.get("id").asText()));
        return ids;
    }

    private List<String> earnedOn() {
        List<String> days = new ArrayList<>();
        TestApi.json(api.get(BASE + "/chests")).get("chests").forEach(c -> days.add(c.get("earnedOn").asText()));
        return days;
    }

    /** Todos los cofres, también los bloqueados, leídos de la base de la mini app. */
    private List<LootMapper.Chest> allChests() {
        return registry.find("lootboxes").orElseThrow().store()
                .read(s -> s.getMapper(LootMapper.class).unlocked("9999-12-31"));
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

    // --- Cofres conseguidos ---

    @Test
    void lb05_chests_of_a_day_unlock_at_8_of_the_next_day() {
        points("2026-11-20", "5.5");
        assertThat(chests()).isEmpty();

        clock.set("2026-11-21T07:59:59");
        assertThat(chests()).isEmpty();

        clock.set("2026-11-21T08:00");
        assertThat(chests()).hasSize(5);
        assertThat(earnedOn()).containsOnly("2026-11-20");
    }

    @Test
    void lb05_unlocked_chests_accumulate_and_never_expire() {
        points("2026-11-20", "2");
        clock.set("2026-11-23T09:00");
        points("2026-11-21", "1");
        points("2026-11-22", "3");
        clock.set("2026-12-30T09:00");

        assertThat(earnedOn()).containsExactly("2026-11-20", "2026-11-20", "2026-11-21", "2026-11-22", "2026-11-22",
                "2026-11-22");
    }

    @Test
    void lb02_one_chest_per_whole_pe_up_to_8_and_they_are_never_taken_away() {
        points("2026-11-20", "11");
        points("2026-11-20", "3");
        chests();
        clock.set("2026-11-21T08:00");
        points("2026-11-21", "2.9");
        points("2026-11-21", "4");
        chests();
        assertThat(allChests()).extracting(LootMapper.Chest::earnedOn)
                .containsExactly("2026-11-20", "2026-11-20", "2026-11-20", "2026-11-20", "2026-11-20", "2026-11-20",
                        "2026-11-20", "2026-11-20", "2026-11-21", "2026-11-21", "2026-11-21", "2026-11-21");
    }

    @Test
    void lb04_a_repeated_message_creates_no_more_chests() {
        points("2026-11-20", "3");
        points("2026-11-20", "3");
        clock.set("2026-11-21T08:00");
        chests();
        points("2026-11-20", "3");
        assertThat(chests()).hasSize(3);
    }

    @Test
    void lb01_lb03_days_before_the_start_future_days_and_invalid_messages_give_nothing() {
        points("2026-11-19", "5");
        points("2026-11-21", "5");
        points("2026-11-20", "-1");
        points("2026-11-20", "\"muchos\"");
        center.forApp(GESTASK).send("lootboxes", "effort-points", "{\"date\":\"20/11/2026\",\"points\":4}");
        center.forApp(GESTASK).send("lootboxes", "other-type", "{\"date\":\"2026-11-20\",\"points\":4}");
        center.forApp(registry.find("inventory").orElseThrow().manifest())
                .send("lootboxes", "effort-points", "{\"date\":\"2026-11-20\",\"points\":4}");
        // El día futuro se juzga al leer el mensaje, hoy.
        chests();
        clock.set("2026-11-25T09:00");

        assertThat(chests()).isEmpty();
        assertThat(allChests()).isEmpty();
        // LB-04: todos se confirmaron, aunque se descartaran.
        assertThat(center.forApp(registry.find("lootboxes").orElseThrow().manifest()).pending()).isEmpty();
    }

    @Test
    void lb01_the_start_date_is_kept_across_restarts() {
        restart();
        clock.set("2026-12-01T09:00");
        restart();
        points("2026-11-25", "2");
        assertThat(chests()).hasSize(2);
    }

    @Test
    void lb02_messages_are_read_at_start() {
        points("2026-11-20", "2");
        restart();
        assertThat(allChests()).hasSize(2);
    }

    @Test
    void lb06_earning_chests_announces_nothing() {
        points("2026-11-20", "8");
        chests();
        clock.set("2026-11-21T08:00");
        api.post(BASE + "/chests/open-all", BASIC);
        assertThat(notified).isEmpty();
        assertThat(consoles).isEmpty();
    }

    // --- Apertura ---

    @Test
    void lb10_lb13_opening_gives_one_to_three_items_of_the_table_and_only_once() {
        points("2026-11-20", "1");
        clock.set("2026-11-21T08:00");
        String id = chests().get(0);

        HttpResponse<String> r = api.post(BASE + "/chests/" + id + "/open", BASIC);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode opened = TestApi.json(r);
        assertThat(opened.get("chest").asText()).isEqualTo(id);
        assertThat(opened.get("items").size()).isBetween(1, 3);
        opened.get("items").forEach(item -> {
            assertThat(item.get("id").asText()).isIn(ITEMS);
            assertThat(item.get("name").asText()).startsWith("Orbe ");
            assertThat(item.get("rarity").asText()).isIn("common", "uncommon", "rare", "epic", "legendary");
        });

        assertThat(chests()).isEmpty();
        assertError(api.post(BASE + "/chests/" + id + "/open", BASIC), 409, "chest_opened");
        assertError(api.post(BASE + "/chests/no-existe/open", BASIC), 404, "chest_not_found");
    }

    @Test
    void lb10_a_locked_chest_cannot_be_opened() {
        points("2026-11-20", "1");
        chests();
        String id = allChests().get(0).id();
        assertError(api.post(BASE + "/chests/" + id + "/open", BASIC), 409, "chest_locked");
        clock.set("2026-11-21T08:00");
        assertThat(api.post(BASE + "/chests/" + id + "/open", BASIC).statusCode()).isEqualTo(200);
    }

    @Test
    void lb11_open_all_opens_every_unlocked_chest_from_the_oldest() {
        points("2026-11-20", "2");
        clock.set("2026-11-21T09:00");
        points("2026-11-21", "3");
        List<String> unlocked = chests();
        assertThat(unlocked).hasSize(2);

        JsonNode r = TestApi.json(api.post(BASE + "/chests/open-all", BASIC));
        List<String> opened = new ArrayList<>();
        r.get("opened").forEach(o -> opened.add(o.get("chest").asText()));
        assertThat(opened).containsExactlyElementsOf(unlocked);
        assertThat(chests()).isEmpty();
        // Los de hoy siguen bloqueados.
        assertThat(allChests()).hasSize(3);

        JsonNode none = TestApi.json(api.post(BASE + "/chests/open-all", BASIC));
        assertThat(none.get("opened")).isEmpty();
    }

    // --- Entrega a «Inventario» ---

    @Test
    void lb14_opened_items_reach_the_inventory() {
        points("2026-11-20", "8");
        clock.set("2026-11-21T08:00");
        assertThat(chests()).hasSize(8);
        JsonNode r = TestApi.json(api.post(BASE + "/chests/open-all", BASIC));
        int items = 0;
        for (JsonNode o : r.get("opened")) {
            items += o.get("items").size();
        }
        assertThat(items).isBetween(8, 24);
        assertThat(inventoryTotal()).isEqualTo(items);
    }

    @Test
    void lb15_a_failed_delivery_is_retried_and_opening_does_not_fail() {
        points("2026-11-20", "2");
        clock.set("2026-11-21T08:00");
        List<String> ids = chests();
        inventoryDown.set(true);

        HttpResponse<String> first = api.post(BASE + "/chests/" + ids.get(0) + "/open", BASIC);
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

    /** Deja cofres desbloqueados, hasta 8. */
    private List<String> unlock(int count) {
        points("2026-11-20", String.valueOf(count));
        clock.set("2026-11-21T08:00");
        List<String> ids = chests();
        assertThat(ids).hasSize(count);
        return ids;
    }

    private void download() {
        HttpResponse<String> r = api.post(BASE + "/pokedex/download", "");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    private boolean pokedexReady() {
        return TestApi.json(api.get(BASE + "/chests")).get("pokedex").asBoolean();
    }

    private JsonNode openPokemon(String id) {
        HttpResponse<String> r = api.post(BASE + "/chests/" + id + "/open", POKEMON);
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
    void lb10_the_kind_is_required_and_an_invalid_one_opens_nothing() {
        String id = unlock(1).get(0);
        for (String body : List.of("", "{}", "{\"kind\":\"gold\"}", "[]", "no es json")) {
            assertError(api.post(BASE + "/chests/" + id + "/open", body), 400, "invalid_kind");
            assertError(api.post(BASE + "/chests/open-all", body), 400, "invalid_kind");
        }
        assertThat(chests()).containsExactly(id);
    }

    @Test
    void lb34_lb36_the_pokedex_is_downloaded_once_from_the_two_servers_and_only_on_request() {
        unlock(1);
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
    void lb37_without_the_pokedex_only_basic_chests_open() {
        List<String> ids = unlock(2);
        assertError(api.post(BASE + "/chests/" + ids.get(0) + "/open", POKEMON), 409, "pokedex_missing");
        assertError(api.post(BASE + "/chests/open-all", POKEMON), 409, "pokedex_missing");
        assertThat(chests()).isEqualTo(ids);
        assertThat(api.post(BASE + "/chests/" + ids.get(0) + "/open", BASIC).statusCode()).isEqualTo(200);
    }

    @Test
    void lb30_lb32_a_pokemon_chest_gives_pokemon_of_the_rolled_rarity() {
        String id = unlock(1).get(0);
        download();
        random.chest(ScriptedRandom.COMMON, 10, ScriptedRandom.RARE, 0, ScriptedRandom.LEGENDARY, 4);

        JsonNode items = openPokemon(id);
        // El 25 es el undécimo de los comunes; el 1, el primero de los raros; el 151, el último legendario.
        assertThat(idsOf(items)).containsExactly("pokemon-025", "pokemon-001", "pokemon-151");
        JsonNode first = items.get(0);
        assertThat(first.get("name").asText()).isEqualTo(FakePokeApi.name(25));
        assertThat(first.get("rarity").asText()).isEqualTo("common");
        assertThat(first.get("number").asInt()).isEqualTo(25);
        assertThat(first.get("sprite").asText()).startsWith("data:image/png;base64,iVBORw0KGgo");
        assertThat(first.has("duplicateOf")).isFalse();
        assertThat(items.get(2).get("rarity").asText()).isEqualTo("legendary");
        assertError(api.post(BASE + "/chests/" + id + "/open", POKEMON), 409, "chest_opened");
    }

    @Test
    void lb33_a_repeated_pokemon_becomes_the_orb_of_its_rarity() {
        List<String> ids = unlock(3);
        download();

        // Repetido dentro del mismo cofre.
        random.chest(ScriptedRandom.RARE, 0, ScriptedRandom.RARE, 0);
        JsonNode items = openPokemon(ids.get(0));
        assertThat(idsOf(items)).containsExactly("pokemon-001", "orb-blue");
        assertThat(items.get(1).get("name").asText()).isEqualTo("Orbe azul");
        assertThat(items.get(1).get("duplicateOf").asText()).isEqualTo(FakePokeApi.name(1));
        assertThat(items.get(1).has("sprite")).isFalse();

        // Repetido de un cofre anterior, también tras reiniciar.
        restart();
        random.chest(ScriptedRandom.RARE, 0);
        assertThat(idsOf(openPokemon(ids.get(1)))).containsExactly("orb-blue");

        // Un cofre básico no se ve afectado.
        JsonNode basic = TestApi.json(api.post(BASE + "/chests/" + ids.get(2) + "/open", BASIC)).get("items");
        assertThat(ITEMS).containsAll(idsOf(basic));
        basic.forEach(i -> assertThat(i.has("duplicateOf")).isFalse());
    }

    @Test
    void lb11_lb33_open_all_detects_repeated_pokemon_between_chests() {
        unlock(2);
        download();
        random.chest(ScriptedRandom.LEGENDARY, 3);
        random.chest(ScriptedRandom.LEGENDARY, 3, ScriptedRandom.LEGENDARY, 0);

        JsonNode opened = TestApi.json(api.post(BASE + "/chests/open-all", POKEMON)).get("opened");
        assertThat(idsOf(opened.get(0).get("items"))).containsExactly("pokemon-150");
        assertThat(idsOf(opened.get(1).get("items"))).containsExactly("orb-gold", "pokemon-144");
        assertThat(caught()).containsExactly(144, 150);
    }

    @Test
    void lb14_lb38_the_pokedex_and_the_pokemon_reach_the_inventory() {
        String id = unlock(1).get(0);
        download();
        JsonNode entries = inventoryPokedex();
        assertThat(entries).hasSize(151);
        assertThat(caught()).isEmpty();

        random.chest(ScriptedRandom.COMMON, 10, ScriptedRandom.COMMON, 10);
        openPokemon(id);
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
        // IN-07: el Pokémon no cuenta como objeto; el orbe del repetido, sí.
        assertThat(inventoryTotal()).isEqualTo(1);
    }

    @Test
    void lb38_a_failed_delivery_of_the_pokedex_is_retried_and_the_download_does_not_fail() {
        String id = unlock(1).get(0);
        inventoryDown.set(true);
        download();
        random.chest(ScriptedRandom.COMMON, 10);
        openPokemon(id);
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

    @Test
    void p08_a_base_from_before_the_pokemon_chests_keeps_its_chests_and_rewards() {
        AppPaths old = new AppPaths(dir.resolve("old"), dir.resolve("old-config"), dir.resolve("old/backups"));
        try (Store store = Store.open(dir.resolve("old/apps/lootboxes/data.db"), "lootboxes",
                List.of("db/apps/lootboxes/V001__initial.sql"), List.of(LootMapper.class), dir.resolve("old/backups"))) {
            store.write(s -> {
                LootMapper m = s.getMapper(LootMapper.class);
                m.start("2026-11-01");
                m.insertChest("opened", "2026-11-02", 1);
                m.insertChest("closed", "2026-11-02", 2);
                m.markOpened("opened", "2026-11-03T09:00:00Z");
                m.insertReward("opened", 1, "orb-gold");
                return null;
            });
        }
        try (AppRegistry migrated = AppRegistry.start(
                new AppCatalog(List.of(new LootboxesApp(ZONE, random, pokeApi), new InventoryApp())), old, clock,
                manifest -> (title, text, kind, path) -> { }, manifest -> name -> null, center::forApp)) {
            Store store = migrated.find("lootboxes").orElseThrow().store();
            List<LootMapper.Chest> unlocked = store.read(s -> s.getMapper(LootMapper.class).unlocked("2026-11-02"));
            assertThat(unlocked).extracting(LootMapper.Chest::id).containsExactly("closed");
            List<String> rewards = store.read(s -> s.getMapper(LootMapper.class).rewards("opened"));
            assertThat(rewards).containsExactly("orb-gold");
            int pokemon = store.read(s -> s.getMapper(LootMapper.class).pokemonCount());
            assertThat(pokemon).isZero();
        }
    }
}
