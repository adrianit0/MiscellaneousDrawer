package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.AppCategory;
import dev.cajonsastre.platform.AppColor;
import dev.cajonsastre.platform.AppContext;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.AppRoutes;
import dev.cajonsastre.platform.MiniApp;
import dev.cajonsastre.platform.Store;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «Inventario» (IN-01 a IN-44, ADR-0026, ADR-0046, ADR-0047): los tokens que dan los PE de «Gestask», los cofres sin
 * abrir, los objetos y los Pokémon que llegan de «Lootboxes» por el buzón de la plataforma (ADR-0025), y la Tienda.
 */
public final class InventoryApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("inventory", "Inventario",
            "Tokens, cofres, objetos, Pokédex y tienda", "inventory", AppColor.VIOLET, AppCategory.LEISURE,
            List.of("objetos", "orbes", "ocio", "recompensas", "cofres", "tokens", "tienda", "balls", "pokédex"), false);
    /** IN-03, IN-10: de la peor rareza a la mejor. */
    static final List<String> RARITIES = List.of("common", "uncommon", "rare", "epic", "legendary");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ZoneId zone;

    public InventoryApp() {
        this(ZoneId.systemDefault());
    }

    /** Para las pruebas: la zona horaria. */
    public InventoryApp(ZoneId zone) {
        this.zone = zone;
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/inventory/V001__initial.sql", "db/apps/inventory/V002__pokedex.sql",
                "db/apps/inventory/V003__shop.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(ItemMapper.class, PokedexMapper.class, ShopMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) {
        Store store = context.store();
        Tokens tokens = new Tokens(store, context.clock(), zone);
        Shop shop = new Shop(store, context.messages(), tokens, context.clock());
        Inbox inbox = new Inbox(store, context.messages(), tokens, context.clock());
        // IN-01, IN-43: al arrancar y antes de responder a cualquier ruta.
        Runnable sync = () -> {
            inbox.receive();
            shop.deliver();
        };
        tokens.begin();
        sync.run();

        routes.get("/items", ctx -> {
            sync.run();
            ctx.json(store.read(s -> {
                ShopMapper m = s.getMapper(ShopMapper.class);
                List<ItemMapper.Item> items = new ArrayList<>(s.getMapper(ItemMapper.class).all());
                // IN-10: de la mejor rareza a la peor y, dentro, por nombre.
                items.sort(Comparator.comparingInt((ItemMapper.Item i) -> -RARITIES.indexOf(i.rarity()))
                        .thenComparing(ItemMapper.Item::name));
                return Map.of("tokens", tokens.balance(m), "chests", Shop.chests(m), "items", items);
            }));
        });

        // IN-14, IN-15
        routes.get("/pokedex", ctx -> {
            sync.run();
            ctx.json(Map.of("entries", store.read(s -> s.getMapper(PokedexMapper.class).all()).stream()
                    .map(InventoryApp::view).toList()));
        });

        // IN-22, IN-40
        routes.get("/shop", ctx -> {
            sync.run();
            ctx.json(shop.view());
        });
        routes.post("/shop/{product}/buy", ctx -> {
            sync.run();
            shop.buy(ctx.pathParam("product"), quantity(ctx.body()));
            ctx.json(shop.view());
        });
    }

    /** IN-40: la cantidad del cuerpo, o 0 si no es un entero. */
    private static int quantity(String body) {
        try {
            JsonNode node = JSON.readTree(body);
            JsonNode quantity = node == null ? null : node.path("quantity");
            return quantity != null && quantity.isIntegralNumber() && quantity.canConvertToInt() ? quantity.intValue() : 0;
        } catch (JsonProcessingException e) {
            return 0;
        }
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
}
