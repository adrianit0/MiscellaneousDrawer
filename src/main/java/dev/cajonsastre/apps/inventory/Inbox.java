package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.Message;
import dev.cajonsastre.platform.Messages;
import dev.cajonsastre.platform.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Lo que llega por el buzón (IN-01 a IN-07, IN-31, IN-34): lo que dan los cofres, la Pokédex y los PE. */
final class Inbox {

    static final String LOOTBOXES = "lootboxes";
    static final String GESTASK = "gestask";
    static final String REWARDS = "chest-rewards";
    static final String POKEDEX = "pokedex";
    static final String POINTS = "effort-points";
    static final String OLD_CHESTS = "chests-to-tokens";
    /** IN-04: los de la primera generación. */
    static final int POKEMON = 151;
    private static final String SPRITE = "data:image/png;base64,";

    private static final Logger log = LoggerFactory.getLogger(Inbox.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Un objeto de un mensaje; pokemon: su número si es un Pokémon (IN-07) o null. */
    private record Received(String id, String name, String rarity, Integer pokemon) {
    }

    private final Store store;
    private final Messages messages;
    private final Tokens tokens;
    private final Clock clock;

    Inbox(Store store, Messages messages, Tokens tokens, Clock clock) {
        this.store = store;
        this.messages = messages;
        this.tokens = tokens;
        this.clock = clock;
    }

    /** IN-01 a IN-05: cada mensaje en su transacción, confirmado después. */
    void receive() {
        List<Message> batch;
        while (!(batch = messages.pending()).isEmpty()) {
            for (Message message : batch) {
                String problem = apply(message);
                if (problem != null) {
                    // IN-04, IN-32, S-21: sin el contenido.
                    log.warn("Mensaje {} de {} descartado: {}", message.id(), message.sender(), problem);
                }
                messages.ack(message.id());
            }
        }
    }

    /** null si se aplicó o ya estaba; si no, por qué se descarta (IN-04, IN-32). */
    private String apply(Message message) {
        boolean lootboxes = LOOTBOXES.equals(message.sender());
        // IN-31: «Lootboxes» pasa los que le quedaron sin leer (LB-09).
        if (POINTS.equals(message.type()) && (lootboxes || GESTASK.equals(message.sender()))) {
            return tokens.points(message.content());
        }
        if (!lootboxes) {
            return "remitente desconocido";
        }
        return switch (message.type()) {
            case REWARDS -> applyRewards(message);
            case POKEDEX -> applyPokedex(message);
            case OLD_CHESTS -> tokens.convert(message.content());
            default -> "tipo desconocido";
        };
    }

    /** IN-06: todas las fichas del mensaje o ninguna (IN-04). */
    private String applyPokedex(Message message) {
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
        return InventoryApp.RARITIES.contains(rarity) ? rarity : "common";
    }

    private String applyRewards(Message message) {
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
            s.getMapper(ShopMapper.class).removeChest(chest);
            for (Received item : items) {
                if (item.pokemon() != null) {
                    // IN-07
                    s.getMapper(PokedexMapper.class).caught(item.pokemon(), at);
                } else {
                    m.add(item.id(), item.name(), item.rarity(), 1, at);
                }
            }
            return null;
        });
        return null;
    }
}
