package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.AppCategory;
import dev.cajonsastre.platform.AppColor;
import dev.cajonsastre.platform.AppContext;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.AppRoutes;
import dev.cajonsastre.platform.Message;
import dev.cajonsastre.platform.Messages;
import dev.cajonsastre.platform.MiniApp;
import dev.cajonsastre.platform.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «Inventario» (IN-01 a IN-21, ADR-0026, ADR-0046): los objetos y los Pokémon que llegan de los cofres de «Lootboxes»
 * por el buzón de la plataforma (ADR-0025), con cuántos hay de cada objeto y la Pokédex de la primera generación.
 */
public final class InventoryApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("inventory", "Inventario",
            "Los objetos conseguidos en los cofres", "inventory", AppColor.VIOLET, AppCategory.LEISURE,
            List.of("objetos", "orbes", "ocio", "recompensas", "cofres"), false);
    static final String SENDER = "lootboxes";
    static final String REWARDS = "chest-rewards";
    static final String POKEDEX = "pokedex";
    /** IN-04: los de la primera generación. */
    static final int POKEMON = 151;
    private static final String SPRITE = "data:image/png;base64,";
    /** IN-03, IN-10: de la peor rareza a la mejor. */
    static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic", "legendary");

    private static final Logger log = LoggerFactory.getLogger(InventoryApp.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Un objeto de un mensaje; pokemon: su número si es un Pokémon (IN-07) o null. */
    private record Received(String id, String name, String rarity, Integer pokemon) {
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/inventory/V001__initial.sql", "db/apps/inventory/V002__pokedex.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(ItemMapper.class, PokedexMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) {
        Store store = context.store();
        Messages messages = context.messages();
        Clock clock = context.clock();
        receive(store, messages, clock);

        routes.get("/items", ctx -> {
            receive(store, messages, clock);
            List<ItemMapper.Item> items = new ArrayList<>(store.read(s -> s.getMapper(ItemMapper.class).all()));
            // IN-10: de la mejor rareza a la peor y, dentro, por nombre.
            items.sort(Comparator.comparingInt((ItemMapper.Item i) -> -RARITIES.indexOf(i.rarity()))
                    .thenComparing(ItemMapper.Item::name));
            ctx.json(Map.of("items", items));
        });

        // IN-14, IN-15
        routes.get("/pokedex", ctx -> {
            receive(store, messages, clock);
            ctx.json(Map.of("entries", store.read(s -> s.getMapper(PokedexMapper.class).all()).stream()
                    .map(InventoryApp::view).toList()));
        });
    }

    /** IN-15: de uno que falta, solo el número y el sprite. */
    private static Map<String, Object> view(PokedexMapper.Entry e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("number", e.number());
        out.put("sprite", e.sprite());
        out.put("caught", e.caughtAt() == null ? null : Map.of("name", e.name(), "genus", e.genus(),
                "description", e.description(), "types", List.of(e.types().split(",")), "height", e.height(),
                "weight", e.weight(), "rarity", e.rarity(), "caughtAt", e.caughtAt()));
        return out;
    }

    /** IN-01 a IN-05: cada mensaje en su transacción, confirmado después. */
    private static void receive(Store store, Messages messages, Clock clock) {
        List<Message> batch;
        while (!(batch = messages.pending()).isEmpty()) {
            for (Message message : batch) {
                String problem = apply(store, clock, message);
                if (problem != null) {
                    // IN-04, S-21: sin el contenido.
                    log.warn("Mensaje {} de {} descartado: {}", message.id(), message.sender(), problem);
                }
                messages.ack(message.id());
            }
        }
    }

    /** null si se aplicó o ya estaba; si no, por qué se descarta (IN-04). */
    private static String apply(Store store, Clock clock, Message message) {
        if (!SENDER.equals(message.sender())) {
            return "remitente desconocido";
        }
        return switch (message.type()) {
            case REWARDS -> applyRewards(store, clock, message);
            case POKEDEX -> applyPokedex(store, message);
            default -> "tipo desconocido";
        };
    }

    /** IN-06: todas las fichas del mensaje o ninguna (IN-04). */
    private static String applyPokedex(Store store, Message message) {
        List<PokedexMapper.Entry> entries = new ArrayList<>();
        try {
            JsonNode list = JSON.readTree(message.content()).path("entries");
            if (!list.isArray()) {
                return "faltan las fichas";
            }
            for (JsonNode e : list) {
                List<String> types = new ArrayList<>();
                e.path("types").forEach(t -> types.add(t.asText("")));
                PokedexMapper.Entry entry = new PokedexMapper.Entry(e.path("number").asInt(), e.path("name").asText(""),
                        e.path("genus").asText(""), e.path("description").asText(""), String.join(",", types),
                        e.path("height").asInt(), e.path("weight").asInt(), rarity(e), e.path("sprite").asText(""), null);
                if (!isPokemon(entry.number()) || entry.name().isBlank() || entry.genus().isBlank()
                        || entry.description().isBlank() || entry.types().isBlank()
                        || !entry.sprite().startsWith(SPRITE)) {
                    return "una ficha de la Pokédex está incompleta";
                }
                entries.add(entry);
            }
        } catch (Exception e) {
            return "contenido no válido";
        }
        store.write(s -> {
            PokedexMapper m = s.getMapper(PokedexMapper.class);
            entries.forEach(m::save);
            return null;
        });
        return null;
    }

    private static boolean isPokemon(int number) {
        return number >= 1 && number <= POKEMON;
    }

    /** IN-03: una rareza desconocida es «common». */
    private static String rarity(JsonNode node) {
        String rarity = node.path("rarity").asText("");
        return RARITIES.contains(rarity) ? rarity : "common";
    }

    private static String applyRewards(Store store, Clock clock, Message message) {
        String chest;
        List<Received> items = new ArrayList<>();
        try {
            JsonNode body = JSON.readTree(message.content());
            chest = body.path("chest").asText("");
            if (chest.isBlank()) {
                return "falta el cofre";
            }
            if (!body.path("items").isArray()) {
                return "faltan los objetos";
            }
            for (JsonNode item : body.path("items")) {
                String id = item.path("id").asText("");
                String name = item.path("name").asText("");
                if (id.isBlank() || name.isBlank()) {
                    return "un objeto no tiene identificador o nombre";
                }
                Integer pokemon = null;
                if (item.has("pokemon")) {
                    pokemon = item.path("pokemon").asInt();
                    if (!isPokemon(pokemon)) {
                        return "un Pokémon no es de la primera generación";
                    }
                }
                items.add(new Received(id, name, rarity(item), pokemon));
            }
        } catch (Exception e) {
            return "contenido no válido";
        }
        String at = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
        store.write(s -> {
            ItemMapper m = s.getMapper(ItemMapper.class);
            // IN-02: cada cofre se suma una sola vez.
            if (m.received(chest) > 0) {
                return null;
            }
            m.receive(chest, at);
            for (Received item : items) {
                if (item.pokemon() != null) {
                    // IN-07
                    s.getMapper(PokedexMapper.class).caught(item.pokemon(), at);
                } else {
                    m.add(item.id(), item.name(), item.rarity(), at);
                }
            }
            return null;
        });
        return null;
    }
}
