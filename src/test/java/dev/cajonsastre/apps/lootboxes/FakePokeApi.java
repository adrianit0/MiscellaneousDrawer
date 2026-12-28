package dev.cajonsastre.apps.lootboxes;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * PokéAPI simulada, para probar la descarga sin contactar con ningún servidor (ADR-0046). Da 151 criaturas inventadas
 * (S-31), con la forma de la respuesta real.
 */
final class FakePokeApi implements Transport {

    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 1, 2, 3};
    private static final ObjectMapper JSON = new ObjectMapper();

    final List<URI> requests = new CopyOnWriteArrayList<>();
    final List<String> queries = new CopyOnWriteArrayList<>();
    /** Si es true, no hay contacto. */
    volatile boolean offline;
    /** Si no es null, la respuesta a la consulta de datos. */
    volatile Reply dataReply;
    /** Cambia los datos antes de responder. */
    volatile Consumer<ArrayNode> edit = list -> { };
    /** El número cuyo sprite responde spriteReply; si spriteReply es null, no hay contacto al pedirlo. */
    volatile int failingSprite;
    volatile Reply spriteReply;
    /** Cuántos sprites se pidieron a la vez, como mucho. */
    final AtomicInteger mostAtOnce = new AtomicInteger();
    private final AtomicInteger now = new AtomicInteger();
    /** Los bytes de los sprites. */
    volatile byte[] sprite = PNG;

    static String name(int number) {
        return "Criatura " + number;
    }

    private static ObjectNode species(int number) {
        ObjectNode species = JSON.createObjectNode().put("id", number);
        species.putArray("pokemonspeciesnames").addObject().put("name", name(number)).put("genus", "Criatura inventada");
        species.putArray("pokemonspeciesflavortexts").addObject()
                .put("flavor_text", "Vive en las pruebas\ndel número " + number + ".");
        ObjectNode pokemon = species.putArray("pokemons").addObject().put("height", number).put("weight", number * 10);
        ArrayNode types = pokemon.putArray("pokemontypes");
        for (String type : number % 2 == 0 ? List.of("Papel") : List.of("Papel", "Tinta")) {
            types.addObject().putObject("type").putArray("typenames").addObject().put("name", type);
        }
        return species;
    }

    @Override
    public Reply query(URI uri, String json, int max) throws IOException {
        requests.add(uri);
        queries.add(json);
        if (offline) {
            throw new IOException("Sin red");
        }
        if (dataReply != null) {
            return dataReply;
        }
        ObjectNode body = JSON.createObjectNode();
        ArrayNode list = body.putObject("data").putArray("pokemonspecies");
        for (int n = 1; n <= PokemonTable.COUNT; n++) {
            list.add(species(n));
        }
        edit.accept(list);
        return text(200, body.toString());
    }

    @Override
    public Reply image(URI uri, int max) throws IOException, InterruptedException {
        requests.add(uri);
        mostAtOnce.accumulateAndGet(now.incrementAndGet(), Math::max);
        try {
            Thread.sleep(1);
            return reply(uri);
        } finally {
            now.decrementAndGet();
        }
    }

    private Reply reply(URI uri) throws IOException {
        if (uri.toString().endsWith("/" + failingSprite + ".png")) {
            if (spriteReply == null) {
                throw new IOException("Conexión cortada");
            }
            return spriteReply;
        }
        return new Reply(200, sprite);
    }

    static Reply text(int status, String body) {
        return new Reply(status, body.getBytes(StandardCharsets.UTF_8));
    }
}
