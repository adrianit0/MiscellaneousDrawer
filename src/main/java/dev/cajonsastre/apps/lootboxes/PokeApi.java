package dev.cajonsastre.apps.lootboxes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.ApiError;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * LB-34, LB-35: los 151 Pokémon de la primera generación en español de España, con su sprite, desde PokéAPI (ADR-0046).
 * O devuelve los 151 completos o lanza.
 */
final class PokeApi {

    /** LB-34, LB-36: las dos únicas direcciones. */
    static final URI DATA = URI.create("https://graphql.pokeapi.co/v1beta2");
    static final String SPRITES = "https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/";
    static final int MAX_DATA = 1024 * 1024;
    /** LB-35 */
    static final int MAX_SPRITE = 32 * 1024;
    /** LB-34: sprites a la vez. De uno en uno, los 151 tardan medio minuto. */
    static final int PARALLEL = 6;

    /** LB-34: idioma «es», el español de España; la descripción, de la última versión que las tiene todas. */
    static final String QUERY = """
            { pokemonspecies(where: {id: {_lte: 151}}, order_by: {id: asc}) {
                id
                pokemonspeciesnames(where: {language: {name: {_eq: "es"}}}) { name genus }
                pokemonspeciesflavortexts(where: {language: {name: {_eq: "es"}}, version: {name: {_eq: "lets-go-pikachu"}}}) { flavor_text }
                pokemons(where: {is_default: {_eq: true}}) {
                  height weight
                  pokemontypes(order_by: {slot: asc}) { type { typenames(where: {language: {name: {_eq: "es"}}}) { name } } }
                }
            } }""";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    private final Transport transport;

    PokeApi(Transport transport) {
        this.transport = transport;
    }

    List<LootMapper.Pokemon> download() {
        try {
            List<LootMapper.Pokemon> all = new ArrayList<>();
            for (JsonNode species : species()) {
                all.add(parse(species, all.size() + 1));
            }
            return withSprites(all);
        } catch (IOException e) {
            throw new ApiError(502, "pokeapi_unreachable", "No hay contacto con PokéAPI");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiError(502, "pokeapi_unreachable", "Se interrumpió la descarga de la Pokédex");
        }
    }

    /** LB-35: todos con su sprite; el primer fallo, en orden numérico, para la descarga. */
    private List<LootMapper.Pokemon> withSprites(List<LootMapper.Pokemon> all) throws IOException, InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL, r -> {
            Thread t = new Thread(r, "lootboxes-sprites");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<String>> sprites = new ArrayList<>();
            for (LootMapper.Pokemon p : all) {
                sprites.add(pool.submit(() -> sprite(p.number())));
            }
            List<LootMapper.Pokemon> out = new ArrayList<>();
            for (LootMapper.Pokemon p : all) {
                out.add(p.withSprite(sprites.get(p.number() - 1).get()));
            }
            return out;
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case IOException io -> throw io;
                case RuntimeException runtime -> throw runtime;
                default -> throw new IllegalStateException(e.getCause());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private JsonNode species() throws IOException, InterruptedException {
        Transport.Reply reply = transport.query(DATA, JSON.createObjectNode().put("query", QUERY).toString(), MAX_DATA);
        if (reply.status() != 200) {
            throw error("PokéAPI respondió con el error HTTP " + reply.status());
        }
        JsonNode list = null;
        if (reply.body().length <= MAX_DATA) {
            try {
                list = JSON.readTree(reply.body()).path("data").path("pokemonspecies");
            } catch (IOException e) {
                throw error("PokéAPI respondió algo que no es JSON");
            }
        }
        if (list == null || list.size() != PokemonTable.COUNT) {
            throw error("PokéAPI no devolvió los " + PokemonTable.COUNT + " Pokémon");
        }
        return list;
    }

    /** LB-35: un Pokémon completo, todavía sin sprite, o un error. */
    private static LootMapper.Pokemon parse(JsonNode species, int number) {
        JsonNode name = species.path("pokemonspeciesnames").path(0);
        JsonNode pokemon = species.path("pokemons").path(0);
        List<String> types = new ArrayList<>();
        for (JsonNode type : pokemon.path("pokemontypes")) {
            types.add(text(type.path("type").path("typenames").path(0).path("name")));
        }
        LootMapper.Pokemon p = new LootMapper.Pokemon(number, text(name.path("name")), text(name.path("genus")),
                text(species.path("pokemonspeciesflavortexts").path(0).path("flavor_text")), String.join(",", types),
                pokemon.path("height").asInt(), pokemon.path("weight").asInt(), null);
        if (species.path("id").asInt() != number || p.name().isEmpty() || p.genus().isEmpty()
                || p.description().isEmpty() || types.isEmpty() || types.contains("") || p.height() <= 0
                || p.weight() <= 0) {
            throw error("PokéAPI devolvió datos incompletos del Pokémon " + number);
        }
        return p;
    }

    private String sprite(int number) throws IOException, InterruptedException {
        Transport.Reply reply = transport.image(URI.create(SPRITES + number + ".png"), MAX_SPRITE);
        byte[] body = reply.body();
        if (reply.status() != 200 || body.length > MAX_SPRITE || body.length < PNG.length
                || !Arrays.equals(body, 0, PNG.length, PNG, 0, PNG.length)) {
            throw error("No se pudo descargar la imagen del Pokémon " + number);
        }
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(body);
    }

    /** LB-34: los saltos de línea y los espacios repetidos, un espacio. */
    private static String text(JsonNode node) {
        return node.asText("").replaceAll("\\s+", " ").strip();
    }

    private static ApiError error(String message) {
        return new ApiError(502, "pokeapi_error", message);
    }
}
