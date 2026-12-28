package dev.cajonsastre.apps.lootboxes;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.platform.Messages;
import dev.cajonsastre.platform.Store;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** La Pokédex descargada (LB-34 a LB-38): se guarda una sola vez, todo o nada, y se envía a «Inventario» por lotes. */
final class Pokedex {

    static final String ENTRIES = "pokedex";
    /** LB-38: con sprites de unos 800 bytes, un lote ocupa unos 36 KB de los 64 que admite un mensaje (P-29). */
    static final int BATCH = 25;
    /** LB-38: lo que pueden ocupar las fichas de un mensaje, sin el objeto que las envuelve. */
    static final int MAX_BYTES = Messages.MAX_CONTENT - 1024;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Store store;
    private final Messages messages;
    private final PokeApi api;

    Pokedex(Store store, Messages messages, PokeApi api) {
        this.store = store;
        this.messages = messages;
        this.api = api;
    }

    boolean ready() {
        return store.read(s -> s.getMapper(LootMapper.class).pokemonCount()) == PokemonTable.COUNT;
    }

    /** LB-34 a LB-36: una descarga cada vez; con la Pokédex guardada no se conecta. */
    synchronized void download() {
        if (ready()) {
            return;
        }
        List<LootMapper.Pokemon> all = api.download();
        store.write(s -> {
            LootMapper m = s.getMapper(LootMapper.class);
            all.forEach(m::insertPokemon);
            return null;
        });
    }

    /** LB-38: lanza si un envío falla; lo que falta se envía la próxima vez. */
    void deliver() {
        List<LootMapper.Pokemon> batch;
        while (!(batch = store.read(s -> s.getMapper(LootMapper.class).undeliveredPokemon(BATCH))).isEmpty()) {
            ObjectNode body = JSON.createObjectNode();
            ArrayNode entries = body.putArray("entries");
            int bytes = 0;
            for (LootMapper.Pokemon p : batch) {
                ObjectNode entry = entry(p);
                bytes += entry.toString().getBytes(StandardCharsets.UTF_8).length + 1;
                if (bytes > MAX_BYTES && !entries.isEmpty()) {
                    break;
                }
                entries.add(entry);
            }
            messages.send(Chests.INVENTORY, ENTRIES, body.toString());
            int last = batch.get(entries.size() - 1).number();
            store.write(s -> {
                s.getMapper(LootMapper.class).markPokemonDelivered(last);
                return null;
            });
        }
    }

    private static ObjectNode entry(LootMapper.Pokemon p) {
        ObjectNode entry = JSON.createObjectNode().put("number", p.number()).put("name", p.name())
                .put("genus", p.genus()).put("description", p.description());
        ArrayNode types = entry.putArray("types");
        for (String type : p.types().split(",")) {
            types.add(type);
        }
        return entry.put("height", p.height()).put("weight", p.weight())
                .put("rarity", PokemonTable.rarity(p.number())).put("sprite", p.sprite());
    }
}
