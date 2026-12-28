package dev.cajonsastre.apps.lootboxes;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** Las rarezas de los 151 y el sorteo dentro de cada una: LB-31 y LB-32. */
class PokemonTableTest {

    @Test
    void lb31_every_number_from_1_to_151_has_exactly_one_rarity() {
        List<Integer> all = PokemonTable.BY_RARITY.values().stream().flatMap(List::stream).sorted().toList();
        assertThat(all).containsExactlyElementsOf(IntStream.rangeClosed(1, 151).boxed().toList());
        assertThat(PokemonTable.BY_RARITY.get("common")).hasSize(56);
        assertThat(PokemonTable.BY_RARITY.get("uncommon")).hasSize(35);
        assertThat(PokemonTable.BY_RARITY.get("rare")).hasSize(36);
        assertThat(PokemonTable.BY_RARITY.get("epic")).hasSize(19);
        assertThat(PokemonTable.BY_RARITY.get("legendary")).containsExactly(144, 145, 146, 150, 151);
    }

    @Test
    void lb31_the_rarities_are_those_of_the_loot_table() {
        assertThat(PokemonTable.BY_RARITY.keySet())
                .containsExactlyInAnyOrderElementsOf(LootTable.ITEMS.stream().map(LootTable.Item::rarity).toList());
        assertThat(PokemonTable.rarity(25)).isEqualTo("common");
        assertThat(PokemonTable.rarity(150)).isEqualTo("legendary");
        assertThatThrownBy(() -> PokemonTable.rarity(152)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PokemonTable.rarity(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lb32_every_pokemon_of_a_rarity_is_equally_likely() {
        Random random = new Random(20261228);
        Map<Integer, Integer> counts = new HashMap<>();
        int rolls = 190_000;
        for (int i = 0; i < rolls; i++) {
            counts.merge(PokemonTable.pick("epic", random), 1, Integer::sum);
        }
        assertThat(counts.keySet()).containsExactlyInAnyOrderElementsOf(PokemonTable.BY_RARITY.get("epic"));
        counts.values().forEach(n -> assertThat(n / (double) rolls).isCloseTo(1 / 19.0, within(0.004)));
    }

    @Test
    void lb14_item_ids_carry_the_number_in_three_digits() {
        assertThat(PokemonTable.itemId(7)).isEqualTo("pokemon-007");
        assertThat(PokemonTable.number("pokemon-007")).hasValue(7);
        assertThat(PokemonTable.number("orb-white")).isEmpty();
    }
}
