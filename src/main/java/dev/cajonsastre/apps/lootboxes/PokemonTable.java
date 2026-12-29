package dev.cajonsastre.apps.lootboxes;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LB-31, LB-32: la rareza de cada Pokémon de la primera generación, por su número, y el sorteo dentro de una rareza.
 * Cambiar la lista cambia la especificación y exige un ADR.
 */
final class PokemonTable {

    /** LB-30: del 1 al 151. */
    static final int COUNT = 151;

    static final Map<String, List<Integer>> BY_RARITY = Map.of(
            "common", List.of(10, 11, 13, 14, 16, 17, 19, 20, 21, 23, 25, 27, 29, 30, 32, 33, 35, 37, 39, 41, 43, 44,
                    46, 48, 50, 52, 54, 56, 58, 60, 61, 63, 66, 69, 70, 72, 74, 75, 77, 79, 81, 84, 86, 88, 90, 92, 96,
                    98, 100, 104, 109, 111, 116, 118, 120, 129),
            "uncommon", List.of(22, 24, 26, 28, 38, 40, 42, 47, 49, 51, 53, 55, 57, 59, 64, 65, 67, 73, 78, 80, 82, 87,
                    89, 91, 93, 97, 99, 101, 102, 105, 110, 112, 117, 119, 121),
            "rare", List.of(1, 2, 4, 5, 7, 8, 12, 15, 18, 36, 45, 71, 76, 83, 85, 95, 106, 107, 108, 113, 114, 115, 122,
                    124, 125, 126, 128, 132, 133, 137, 138, 139, 140, 141, 147, 148),
            "epic", List.of(3, 6, 9, 31, 34, 62, 68, 94, 103, 123, 127, 130, 131, 134, 135, 136, 142, 143, 149),
            "legendary", List.of(144, 145, 146, 150, 151));

    private static final Map<Integer, String> RARITY = new HashMap<>();
    /** LB-14 */
    private static final Pattern ITEM_ID = Pattern.compile("pokemon-(\\d{3})");

    static {
        BY_RARITY.forEach((rarity, numbers) -> numbers.forEach(n -> RARITY.put(n, rarity)));
    }

    private PokemonTable() {
    }

    static String rarity(int number) {
        String rarity = RARITY.get(number);
        if (rarity == null) {
            throw new IllegalArgumentException("No es un Pokémon de la primera generación: " + number);
        }
        return rarity;
    }

    /** LB-32: uno de los de esa rareza, todos con la misma probabilidad. */
    static int pick(String rarity, RandomGenerator random) {
        List<Integer> numbers = BY_RARITY.get(rarity);
        return numbers.get(random.nextInt(numbers.size()));
    }

    /** LB-39: uno de los de esa rareza que no han salido, todos con la misma probabilidad; vacío si ya salieron todos. */
    static OptionalInt pickMissing(String rarity, Set<Integer> won, RandomGenerator random) {
        List<Integer> missing = BY_RARITY.get(rarity).stream().filter(n -> !won.contains(n)).toList();
        return missing.isEmpty() ? OptionalInt.empty() : OptionalInt.of(missing.get(random.nextInt(missing.size())));
    }

    /** LB-14: el identificador de un Pokémon como recompensa. */
    static String itemId(int number) {
        return "pokemon-%03d".formatted(number);
    }

    /** LB-14: el número de una recompensa, o vacío si no es un Pokémon. */
    static OptionalInt number(String itemId) {
        Matcher m = ITEM_ID.matcher(itemId);
        return m.matches() ? OptionalInt.of(Integer.parseInt(m.group(1))) : OptionalInt.empty();
    }
}
