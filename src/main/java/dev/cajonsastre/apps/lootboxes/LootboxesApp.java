package dev.cajonsastre.apps.lootboxes;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.AppCategory;
import dev.cajonsastre.platform.AppColor;
import dev.cajonsastre.platform.AppContext;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.AppRoutes;
import dev.cajonsastre.platform.MiniApp;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * «Lootboxes» (LB-07 a LB-42, ADR-0026, ADR-0046, ADR-0047): abre los cofres que se compran en la Tienda de
 * «Inventario». Los cofres llegan y lo que dan vuelve por el buzón de la plataforma (ADR-0025).
 */
public final class LootboxesApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("lootboxes", "Lootboxes",
            "Abre los cofres de tu inventario", "chest", AppColor.ORANGE, AppCategory.LEISURE,
            List.of("cofres", "ocio", "orbes", "botín", "daily", "pokémon"), false);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final RandomGenerator random;
    private final Transport transport;

    public LootboxesApp() {
        this(new SecureRandom(), new HttpTransport());
    }

    /** Para las pruebas: el azar y una PokéAPI simulada. */
    LootboxesApp(RandomGenerator random, Transport transport) {
        this.random = random;
        this.transport = transport;
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/lootboxes/V001__initial.sql", "db/apps/lootboxes/V002__pokemon.sql",
                "db/apps/lootboxes/V003__bought_chests.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(LootMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) {
        Pokedex pokedex = new Pokedex(context.store(), context.messages(), new PokeApi(transport));
        Chests chests = new Chests(context.store(), context.messages(), pokedex, context.clock(), random);
        chests.sync();

        routes.get("/chests", ctx -> {
            chests.sync();
            ctx.json(Map.of("chests", chests.unopened().stream()
                    .map(c -> Map.of("id", c.id(), "kind", c.kind())).toList(), "pokedex", pokedex.ready()));
        });
        routes.post("/chests/open-all", ctx -> ctx.json(Map.of("opened", chests.openAll(kind(ctx.body())).stream()
                .map(LootboxesApp::view).toList())));
        routes.post("/chests/{id}/open", ctx -> ctx.json(view(chests.open(ctx.pathParam("id")))));
        // LB-34, LB-38
        routes.post("/pokedex/download", ctx -> {
            pokedex.download();
            chests.deliver();
            ctx.json(Map.of("pokedex", true));
        });
    }

    /** LB-11: el tipo de cofre del cuerpo. */
    private static Kind kind(String body) {
        try {
            JsonNode node = JSON.readTree(body);
            return Kind.find(node == null ? "" : node.path("kind").asText("")).orElseThrow(
                    () -> ApiError.badRequest("invalid_kind", "El tipo de cofre no existe"));
        } catch (JsonProcessingException e) {
            throw ApiError.badRequest("invalid_kind", "El cuerpo no es JSON válido");
        }
    }

    private static Map<String, Object> view(Chests.Opened opened) {
        return Map.of("chest", opened.chest(), "items", opened.items().stream().map(LootboxesApp::view).toList());
    }

    private static Map<String, Object> view(Chests.Reward reward) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", reward.id());
        out.put("name", reward.name());
        out.put("rarity", reward.rarity());
        if (reward.number() != null) {
            out.put("number", reward.number());
            out.put("sprite", reward.sprite());
        }
        if (reward.duplicateOf() != null) {
            out.put("duplicateOf", reward.duplicateOf());
        }
        return out;
    }
}
