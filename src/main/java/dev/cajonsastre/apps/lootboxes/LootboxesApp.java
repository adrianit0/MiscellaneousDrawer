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
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * «Lootboxes» (LB-01 a LB-42, ADR-0026, ADR-0046): cofres que se consiguen con los PE cerrados en «Gestask» y se abren
 * desde las 8:00 del día siguiente, como básicos o de Pokémon. Lo que dan pasa a «Inventario» por el buzón de la
 * plataforma (ADR-0025).
 */
public final class LootboxesApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("lootboxes", "Lootboxes",
            "Cofres que se consiguen con los PE de Gestask", "chest", AppColor.ORANGE, AppCategory.LEISURE,
            List.of("cofres", "ocio", "orbes", "botín", "daily"), false);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ZoneId zone;
    private final RandomGenerator random;
    private final Transport transport;

    public LootboxesApp() {
        this(ZoneId.systemDefault(), new SecureRandom(), new HttpTransport());
    }

    /** Para las pruebas: la zona horaria, el azar y una PokéAPI simulada. */
    LootboxesApp(ZoneId zone, RandomGenerator random, Transport transport) {
        this.zone = zone;
        this.random = random;
        this.transport = transport;
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/lootboxes/V001__initial.sql", "db/apps/lootboxes/V002__pokemon.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(LootMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) {
        Pokedex pokedex = new Pokedex(context.store(), context.messages(), new PokeApi(transport));
        Chests chests = new Chests(context.store(), context.messages(), pokedex, context.clock(), zone, random);
        chests.begin();
        chests.sync();

        routes.get("/chests", ctx -> {
            chests.sync();
            ctx.json(Map.of("chests", chests.unlocked().stream()
                    .map(c -> Map.of("id", c.id(), "earnedOn", c.earnedOn())).toList(), "pokedex", pokedex.ready()));
        });
        routes.post("/chests/open-all", ctx -> ctx.json(Map.of("opened", chests.openAll(kind(ctx.body())).stream()
                .map(LootboxesApp::view).toList())));
        routes.post("/chests/{id}/open", ctx -> ctx.json(view(chests.open(ctx.pathParam("id"), kind(ctx.body())))));
        // LB-34, LB-38
        routes.post("/pokedex/download", ctx -> {
            pokedex.download();
            chests.deliver();
            ctx.json(Map.of("pokedex", true));
        });
    }

    /** LB-10: el tipo de cofre del cuerpo. */
    private static Chests.Kind kind(String body) {
        try {
            JsonNode node = JSON.readTree(body);
            return Chests.Kind.of(node == null ? "" : node.path("kind").asText(""));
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
