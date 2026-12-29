package dev.cajonsastre.apps.lootboxes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.Message;
import dev.cajonsastre.platform.Messages;
import dev.cajonsastre.platform.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Los cofres (LB-07 a LB-15, LB-30 a LB-40): los que llegan comprados de «Inventario», su apertura según su tipo y la
 * entrega de lo que dan.
 */
final class Chests {

    static final String INVENTORY = "inventory";
    static final String BOUGHT = "chests-bought";
    static final String REWARDS = "chest-rewards";
    /** LB-09 */
    static final String OLD_CHESTS = "chests-to-tokens";
    static final String GESTASK = "gestask";
    static final String POINTS = "effort-points";
    /** LB-40: lo que cuesta un cofre especial en la Tienda (IN-41). */
    static final int SPECIAL_PRICE = 5;

    private static final Logger log = LoggerFactory.getLogger(Chests.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Una recompensa: un orbe, una ball o un Pokémon.
     *
     * @param number      el número del Pokémon; null en los demás
     * @param sprite      el del Pokémon; null en los demás
     * @param duplicateOf LB-33: el Pokémon repetido al que sustituye; null si no sustituye a ninguno
     */
    record Reward(String id, String name, String rarity, Integer number, String sprite, String duplicateOf) {
    }

    /** Un cofre abierto y sus recompensas. */
    record Opened(String chest, List<Reward> items) {
    }

    private final Store store;
    private final Messages messages;
    private final Pokedex pokedex;
    private final Clock clock;
    private final RandomGenerator random;

    Chests(Store store, Messages messages, Pokedex pokedex, Clock clock, RandomGenerator random) {
        this.store = store;
        this.messages = messages;
        this.pokedex = pokedex;
        this.clock = clock;
        this.random = random;
    }

    /** LB-07, LB-09, LB-15: lo que hay que hacer antes de responder a la interfaz. */
    void sync() {
        // LB-09: primero los cofres antiguos y después los PE sin leer, que «Inventario» compara con ellos.
        if (convertOldChests()) {
            receive();
        }
        deliver();
    }

    /** Los que están sin abrir, del más antiguo al más nuevo. */
    List<LootMapper.Chest> unopened() {
        return store.read(s -> s.getMapper(LootMapper.class).unopened());
    }

    /** LB-10 */
    Opened open(String id) {
        boolean ready = pokedex.ready();
        Opened opened = store.write(s -> {
            LootMapper m = s.getMapper(LootMapper.class);
            LootMapper.Chest chest = m.find(id);
            if (chest == null) {
                throw ApiError.notFound("chest_not_found", "El cofre no existe");
            }
            if (chest.openedAt() != null) {
                throw new ApiError(409, "chest_opened", "El cofre ya está abierto");
            }
            Kind kind = kind(chest);
            requirePokedex(kind, ready);
            return openOne(m, id, kind, won(m));
        });
        deliver();
        return opened;
    }

    /** LB-11: todos los de un tipo, en una transacción. */
    List<Opened> openAll(Kind kind) {
        requirePokedex(kind, pokedex.ready());
        List<Opened> opened = store.write(s -> {
            LootMapper m = s.getMapper(LootMapper.class);
            List<Opened> all = new ArrayList<>();
            Set<Integer> won = won(m);
            for (LootMapper.Chest chest : m.unopened()) {
                if (kind(chest) == kind) {
                    all.add(openOne(m, chest.id(), kind, won));
                }
            }
            return all;
        });
        deliver();
        return opened;
    }

    /** LB-08: los tipos se comprobaron al recibirlos. */
    private static Kind kind(LootMapper.Chest chest) {
        return Kind.find(chest.kind()).orElseThrow();
    }

    /** LB-37 */
    private static void requirePokedex(Kind kind, boolean ready) {
        if (kind != Kind.BASIC && !ready) {
            throw new ApiError(409, "pokedex_missing", "Falta descargar la Pokédex para abrir cofres de Pokémon");
        }
    }

    /** LB-33, LB-39: los números de los Pokémon que ya salieron. */
    private static Set<Integer> won(LootMapper m) {
        Set<Integer> numbers = new HashSet<>();
        m.wonPokemon().forEach(id -> PokemonTable.number(id).ifPresent(numbers::add));
        return numbers;
    }

    /** won: los Pokémon que ya salieron; se le añaden los nuevos. */
    private Opened openOne(LootMapper m, String id, Kind kind, Set<Integer> won) {
        List<Reward> items = kind.rarity != null ? special(m, kind.rarity, won) : rolled(m, kind, won);
        if (m.markOpened(id, clock.instant().truncatedTo(ChronoUnit.SECONDS).toString()) != 1) {
            throw new ApiError(409, "chest_opened", "El cofre ya está abierto");
        }
        for (int i = 0; i < items.size(); i++) {
            m.insertReward(id, i + 1, items.get(i).id());
        }
        return new Opened(id, items);
    }

    /** LB-12, LB-13, LB-32: de 1 a 3 orbes o Pokémon. */
    private List<Reward> rolled(LootMapper m, Kind kind, Set<Integer> won) {
        List<Reward> items = new ArrayList<>();
        for (LootTable.Item rolled : LootTable.roll(random)) {
            items.add(kind == Kind.BASIC ? reward(rolled, null) : pokemon(m, rolled, won));
        }
        return items;
    }

    /** LB-32, LB-33: un Pokémon de la rareza sorteada o, si ya salió, el orbe o la ball de esa rareza. */
    private Reward pokemon(LootMapper m, LootTable.Item rolled, Set<Integer> won) {
        LootMapper.Pokemon p = m.pokemon(PokemonTable.pick(rolled.rarity(), random));
        if (!won.add(p.number())) {
            return reward(random.nextInt(2) == 0 ? rolled : LootTable.ball(rolled.rarity()), p.name());
        }
        return reward(p);
    }

    /** LB-39, LB-40: uno que no ha salido o, si ya salieron todos, las balls que costó. */
    private List<Reward> special(LootMapper m, String rarity, Set<Integer> won) {
        OptionalInt number = PokemonTable.pickMissing(rarity, won, random);
        if (number.isEmpty()) {
            return Collections.nCopies(SPECIAL_PRICE, reward(LootTable.ball(rarity), null));
        }
        won.add(number.getAsInt());
        return List.of(reward(m.pokemon(number.getAsInt())));
    }

    private static Reward reward(LootMapper.Pokemon p) {
        return new Reward(PokemonTable.itemId(p.number()), p.name(), PokemonTable.rarity(p.number()), p.number(),
                p.sprite(), null);
    }

    private static Reward reward(LootTable.Item item, String duplicateOf) {
        return new Reward(item.id(), item.name(), item.rarity(), null, null, duplicateOf);
    }

    /** LB-09: true si no queda nada por pasar a tokens. */
    private synchronized boolean convertOldChests() {
        String started = store.read(s -> s.getMapper(LootMapper.class).startedOn());
        if (started == null) {
            return true;
        }
        ObjectNode body = JSON.createObjectNode().put("startedOn", started);
        ArrayNode days = body.putArray("days");
        store.read(s -> s.getMapper(LootMapper.class).legacyDays()).forEach(d -> days.addObject().put("date", d.day())
                .put("earned", d.earned()).put("unopened", d.unopened()));
        try {
            messages.send(INVENTORY, OLD_CHESTS, body.toString());
        } catch (RuntimeException e) {
            log.warn("No se pudieron pasar a tokens los cofres antiguos; se reintentará", e);
            return false;
        }
        store.write(s -> {
            LootMapper m = s.getMapper(LootMapper.class);
            m.forgetLegacyDays();
            m.forgetStart();
            return null;
        });
        return true;
    }

    /** LB-07 a LB-09: cada mensaje en su transacción y confirmado después. */
    private void receive() {
        List<Message> batch;
        while (!(batch = messages.pending()).isEmpty()) {
            for (Message message : batch) {
                if (GESTASK.equals(message.sender()) && POINTS.equals(message.type())) {
                    // LB-09
                    try {
                        messages.send(INVENTORY, POINTS, message.content());
                    } catch (RuntimeException e) {
                        log.warn("No se pudieron pasar a «Inventario» unos PE sin leer; se reintentará", e);
                        return;
                    }
                } else {
                    String problem = apply(message);
                    if (problem != null) {
                        // LB-08, S-21: sin el contenido.
                        log.warn("Mensaje {} de {} descartado: {}", message.id(), message.sender(), problem);
                    }
                }
                messages.ack(message.id());
            }
        }
    }

    /** LB-07: null si se aplicó; si no, por qué se descarta (LB-08). */
    private String apply(Message message) {
        if (!INVENTORY.equals(message.sender()) || !BOUGHT.equals(message.type())) {
            return "tipo o remitente desconocido";
        }
        record Bought(String id, Kind kind) {
        }
        List<Bought> chests = new ArrayList<>();
        try {
            JsonNode list = JSON.readTree(message.content()).path("chests");
            if (!list.isArray()) {
                return "faltan los cofres";
            }
            for (JsonNode c : list) {
                String id = c.path("id").asText("");
                Optional<Kind> kind = Kind.find(c.path("kind").asText(""));
                if (id.isBlank() || kind.isEmpty()) {
                    return "un cofre no tiene identificador o es de un tipo desconocido";
                }
                chests.add(new Bought(id, kind.get()));
            }
        } catch (Exception e) {
            return "contenido no válido";
        }
        store.write(s -> {
            LootMapper m = s.getMapper(LootMapper.class);
            chests.forEach(c -> m.insertChest(c.id(), c.kind().id));
            return null;
        });
        return null;
    }

    /**
     * LB-14, LB-15, LB-38: la Pokédex descargada y lo que dio cada cofre abierto pasan a «Inventario»; si un envío falla,
     * se reintenta luego.
     */
    synchronized void deliver() {
        try {
            pokedex.deliver();
        } catch (RuntimeException e) {
            log.warn("No se pudo entregar la Pokédex a «Inventario»; se reintentará", e);
        }
        List<String> pending = store.read(s -> s.getMapper(LootMapper.class).undelivered());
        for (String chest : pending) {
            List<String> items = store.read(s -> s.getMapper(LootMapper.class).rewards(chest));
            ObjectNode body = JSON.createObjectNode().put("chest", chest);
            ArrayNode list = body.putArray("items");
            for (String id : items) {
                OptionalInt number = PokemonTable.number(id);
                if (number.isPresent()) {
                    LootMapper.Pokemon p = store.read(s -> s.getMapper(LootMapper.class).pokemon(number.getAsInt()));
                    list.addObject().put("id", id).put("name", p.name()).put("rarity", PokemonTable.rarity(p.number()))
                            .put("pokemon", p.number());
                    continue;
                }
                LootTable.Item item = LootTable.find(id).orElse(new LootTable.Item(id, id, "common", 0));
                list.addObject().put("id", item.id()).put("name", item.name()).put("rarity", item.rarity());
            }
            try {
                messages.send(INVENTORY, REWARDS, body.toString());
            } catch (RuntimeException e) {
                log.warn("No se pudieron entregar a «Inventario» los objetos del cofre {}; se reintentará", chest, e);
                return;
            }
            store.write(s -> {
                s.getMapper(LootMapper.class).markDelivered(chest);
                return null;
            });
        }
    }
}
