package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.Messages;
import dev.cajonsastre.platform.Store;
import org.apache.ibatis.session.SqlSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** La Tienda (IN-40 a IN-44, ADR-0047): qué se vende, por cuánto, y el envío de los cofres comprados a «Lootboxes». */
final class Shop {

    static final String LOOTBOXES = "lootboxes";
    static final String BOUGHT = "chests-bought";
    /** IN-43: con unos 80 bytes por cofre, unos 40 KB de los 64 que admite un mensaje (P-29). */
    static final int BATCH = 500;
    /** IN-41: lo que cuesta un cofre especial; «Lootboxes» devuelve las mismas (LB-40). */
    static final int SPECIAL_PRICE = 5;
    /** IN-44 */
    static final int EXCHANGE_PRICE = 3;

    private static final Logger log = LoggerFactory.getLogger(Shop.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Una ball, por rareza de la peor a la mejor (LB-33). */
    record Ball(String id, String name, String rarity) {
    }

    record Price(String id, String name, int count) {
    }

    /**
     * IN-41: algo que se vende: un cofre, con su tipo como id, o una ball.
     *
     * @param rarity la que garantiza un cofre especial o la de la ball; null en los demás
     */
    record Product(String id, String name, String rarity, Price price, boolean chest) {

        boolean special() {
            return chest && rarity != null;
        }
    }

    static final List<Ball> BALLS = List.of(
            new Ball("ball-poke", "Poké Ball", "common"),
            new Ball("ball-super", "Super Ball", "uncommon"),
            new Ball("ball-ultra", "Ultra Ball", "rare"),
            new Ball("ball-luxury", "Lujo Ball", "epic"),
            new Ball("ball-master", "Master Ball", "legendary"));
    private static final List<String> SPECIAL_NAMES = List.of("común", "poco común", "raro", "épico", "legendario");
    static final List<Product> PRODUCTS = products();

    /** Un producto en la Tienda, como sale por la API: max, los que se pueden comprar; missing y blocked, IN-25. */
    record Offer(String id, String name, Price price, int max, Integer missing, String blocked) {
    }

    /** Lo que se tiene de una ball. */
    record BallCount(String id, String name, String rarity, int count) {
    }

    record View(int tokens, List<BallCount> balls, List<Offer> products) {
    }

    /** IN-10: los cofres sin abrir de un tipo. */
    record ChestCount(String kind, String name, int count) {
    }

    private final Store store;
    private final Messages messages;
    private final Tokens tokens;
    private final Clock clock;

    Shop(Store store, Messages messages, Tokens tokens, Clock clock) {
        this.store = store;
        this.messages = messages;
        this.tokens = tokens;
        this.clock = clock;
    }

    /** IN-41: la tabla de productos. */
    private static List<Product> products() {
        Price token = new Price(Tokens.ID, Tokens.NAME, 1);
        List<Product> all = new ArrayList<>();
        all.add(new Product("basic", "Cofre de orbes", null, token, true));
        all.add(new Product("pokemon", "Cofre de Pokémon (1.ª generación)", null, token, true));
        for (int i = 0; i < BALLS.size(); i++) {
            Ball ball = BALLS.get(i);
            all.add(new Product("special-" + ball.rarity(), "Cofre especial " + SPECIAL_NAMES.get(i), ball.rarity(),
                    new Price(ball.id(), ball.name(), SPECIAL_PRICE), true));
        }
        for (int i = 1; i < BALLS.size(); i++) {
            Ball ball = BALLS.get(i);
            Ball previous = BALLS.get(i - 1);
            all.add(new Product(ball.id(), ball.name(), ball.rarity(),
                    new Price(previous.id(), previous.name(), EXCHANGE_PRICE), false));
        }
        return List.copyOf(all);
    }

    View view() {
        return store.read(s -> {
            Map<String, Integer> have = have(s);
            return new View(have.get(Tokens.ID),
                    BALLS.stream().map(b -> new BallCount(b.id(), b.name(), b.rarity(), have.getOrDefault(b.id(), 0))).toList(),
                    PRODUCTS.stream().map(p -> offer(s, p, have)).toList());
        });
    }

    /** IN-10: en el orden de la tabla de productos. */
    static List<ChestCount> chests(ShopMapper m) {
        Map<String, Integer> unopened = unopened(m);
        return PRODUCTS.stream().filter(p -> p.chest() && unopened.containsKey(p.id()))
                .map(p -> new ChestCount(p.id(), p.name(), unopened.get(p.id()))).toList();
    }

    private static Map<String, Integer> unopened(ShopMapper m) {
        Map<String, Integer> counts = new HashMap<>();
        m.unopened().forEach(k -> counts.put(k.kind(), k.count()));
        return counts;
    }

    /** Lo que se puede gastar: los tokens desbloqueados y los objetos, por su id. */
    private Map<String, Integer> have(SqlSession s) {
        Map<String, Integer> have = new HashMap<>();
        s.getMapper(ItemMapper.class).all().forEach(i -> have.put(i.id(), i.count()));
        have.put(Tokens.ID, tokens.balance(s.getMapper(ShopMapper.class)).available());
        return have;
    }

    /** IN-23, IN-25, IN-42: cuántos se pueden comprar y, si es un especial, por qué no se puede. */
    private static Offer offer(SqlSession s, Product p, Map<String, Integer> have) {
        int affordable = have.getOrDefault(p.price().id(), 0) / p.price().count();
        if (!p.special()) {
            return new Offer(p.id(), p.name(), p.price(), affordable, null, null);
        }
        ShopMapper m = s.getMapper(ShopMapper.class);
        if (m.entries() == 0) {
            return new Offer(p.id(), p.name(), p.price(), 0, null, "pokedex_missing");
        }
        int missing = m.missing(p.rarity());
        int free = Math.max(0, missing - unopened(m).getOrDefault(p.id(), 0));
        String blocked = missing == 0 ? "complete" : free == 0 ? "covered" : null;
        return new Offer(p.id(), p.name(), p.price(), Math.min(affordable, free), missing, blocked);
    }

    /** IN-40: todo o nada, en una transacción. */
    void buy(String id, int quantity) {
        Product product = PRODUCTS.stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> ApiError.notFound("product_not_found", "El producto no existe"));
        if (quantity < 1) {
            throw ApiError.badRequest("invalid_quantity", "La cantidad debe ser un número entero mayor que 0");
        }
        String at = clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
        store.write(s -> {
            Map<String, Integer> have = have(s);
            Offer offer = offer(s, product, have);
            if ("pokedex_missing".equals(offer.blocked())) {
                throw new ApiError(409, "pokedex_missing", "Falta descargar la Pokédex en Lootboxes");
            }
            if (quantity > have.getOrDefault(product.price().id(), 0) / product.price().count()) {
                throw new ApiError(409, "not_enough", "No tienes suficiente para comprarlo");
            }
            if (quantity > offer.max()) {
                throw new ApiError(409, "none_missing", "No te faltan tantos Pokémon de esa rareza");
            }
            ShopMapper m = s.getMapper(ShopMapper.class);
            ItemMapper items = s.getMapper(ItemMapper.class);
            int price = quantity * product.price().count();
            if (product.price().id().equals(Tokens.ID)) {
                m.spend(price);
            } else {
                items.take(product.price().id(), price);
            }
            if (product.chest()) {
                for (int i = 0; i < quantity; i++) {
                    m.insertChest(UUID.randomUUID().toString(), product.id());
                }
            } else {
                items.add(product.id(), product.name(), product.rarity(), quantity, at);
            }
            return null;
        });
        deliver();
    }

    /** IN-43: los cofres comprados pasan a «Lootboxes»; si un envío falla, se reintenta luego. */
    synchronized void deliver() {
        List<ShopMapper.Chest> batch;
        while (!(batch = store.read(s -> s.getMapper(ShopMapper.class).unsent(BATCH))).isEmpty()) {
            ObjectNode body = JSON.createObjectNode();
            ArrayNode list = body.putArray("chests");
            batch.forEach(c -> list.addObject().put("id", c.id()).put("kind", c.kind()));
            try {
                messages.send(LOOTBOXES, BOUGHT, body.toString());
            } catch (RuntimeException e) {
                log.warn("No se pudieron enviar a «Lootboxes» los cofres comprados; se reintentará", e);
                return;
            }
            long last = batch.getLast().seq();
            store.write(s -> {
                s.getMapper(ShopMapper.class).markSent(last);
                return null;
            });
        }
    }
}
