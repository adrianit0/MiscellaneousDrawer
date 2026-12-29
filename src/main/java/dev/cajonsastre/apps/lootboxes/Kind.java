package dev.cajonsastre.apps.lootboxes;

import java.util.Arrays;
import java.util.Optional;

/** LB-30: el tipo de un cofre. Son los productos de la Tienda de «Inventario» (IN-41). */
enum Kind {
    BASIC("basic", null),
    POKEMON("pokemon", null),
    SPECIAL_COMMON("special-common", "common"),
    SPECIAL_UNCOMMON("special-uncommon", "uncommon"),
    SPECIAL_RARE("special-rare", "rare"),
    SPECIAL_EPIC("special-epic", "epic"),
    SPECIAL_LEGENDARY("special-legendary", "legendary");

    final String id;
    /** LB-39: la rareza que garantiza un cofre especial; null en los demás. */
    final String rarity;

    Kind(String id, String rarity) {
        this.id = id;
        this.rarity = rarity;
    }

    static Optional<Kind> find(String id) {
        return Arrays.stream(values()).filter(k -> k.id.equals(id)).findFirst();
    }
}
