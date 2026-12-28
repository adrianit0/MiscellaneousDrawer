package dev.cajonsastre.apps.inventory;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** La Pokédex y los Pokémon conseguidos (specs/requisitos/inventory.md, «Datos»). */
public interface PokedexMapper {

    /**
     * IN-06: una ficha de la Pokédex.
     *
     * @param types    uno o dos nombres, separados por comas
     * @param height   en decímetros
     * @param weight   en hectogramos
     * @param caughtAt IN-07: cuándo se consiguió; null si falta
     */
    record Entry(int number, String name, String genus, String description, String types, int height, int weight,
                 String rarity, String sprite, String caughtAt) {
    }

    /** IN-14: en orden numérico. */
    @Select("""
            SELECT e.number, e.name, e.genus, e.description, e.types, e.height, e.weight, e.rarity, e.sprite,
              c.caught_at AS caughtAt
            FROM pokedex_entry e LEFT JOIN caught_pokemon c ON c.number = e.number ORDER BY e.number""")
    List<Entry> all();

    /** IN-06: una ficha repetida sustituye a la anterior. */
    @Insert("""
            INSERT OR REPLACE INTO pokedex_entry
              (number, name, genus, description, types, height, weight, rarity, sprite)
            VALUES (#{number}, #{name}, #{genus}, #{description}, #{types}, #{height}, #{weight}, #{rarity}, #{sprite})""")
    void save(Entry entry);

    /** IN-07: uno que ya se tenía conserva su fecha. */
    @Insert("INSERT OR IGNORE INTO caught_pokemon (number, caught_at) VALUES (#{number}, #{at})")
    void caught(@Param("number") int number, @Param("at") String at);
}
