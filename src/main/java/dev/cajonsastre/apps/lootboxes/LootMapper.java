package dev.cajonsastre.apps.lootboxes;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** La base de «Lootboxes» (specs/requisitos/lootboxes.md, «Datos»). */
public interface LootMapper {

    /** Un cofre; openedAt es null si no se ha abierto. */
    record Chest(String id, String kind, String openedAt) {
    }

    /** LB-09: los cofres que dio un día antes de los tokens, y los que seguían sin abrir. */
    record LegacyDay(String day, int earned, int unopened) {
    }

    /**
     * LB-34: un Pokémon de la Pokédex descargada.
     *
     * @param types  uno o dos nombres, separados por comas
     * @param height en decímetros
     * @param weight en hectogramos
     * @param sprite como data:image/png;base64,…
     */
    record Pokemon(int number, String name, String genus, String description, String types, int height, int weight,
                   String sprite) {

        Pokemon withSprite(String sprite) {
            return new Pokemon(number, name, genus, description, types, height, weight, sprite);
        }
    }

    // LB-09

    /** La fecha de inicio de los cofres antiguos; null si nunca los hubo o ya pasaron a tokens. */
    @Select("SELECT value FROM meta WHERE key = 'started_on'")
    String startedOn();

    @Select("SELECT day, earned, unopened FROM legacy_day ORDER BY day")
    List<LegacyDay> legacyDays();

    @Delete("DELETE FROM meta WHERE key = 'started_on'")
    void forgetStart();

    @Delete("DELETE FROM legacy_day")
    void forgetLegacyDays();

    // LB-07

    /** Uno que ya se conoce se ignora. */
    @Insert("INSERT OR IGNORE INTO chest (id, kind) VALUES (#{id}, #{kind})")
    void insertChest(@Param("id") String id, @Param("kind") String kind);

    // LB-10, LB-11

    /** Los que están sin abrir, del más antiguo al más nuevo. */
    @Select("SELECT id, kind, opened_at AS openedAt FROM chest WHERE opened_at IS NULL ORDER BY seq")
    List<Chest> unopened();

    @Select("SELECT id, kind, opened_at AS openedAt FROM chest WHERE id = #{id}")
    Chest find(@Param("id") String id);

    @Update("UPDATE chest SET opened_at = #{at} WHERE id = #{id} AND opened_at IS NULL")
    int markOpened(@Param("id") String id, @Param("at") String at);

    @Insert("INSERT INTO reward (chest_id, position, item_id) VALUES (#{chest}, #{position}, #{item})")
    void insertReward(@Param("chest") String chest, @Param("position") int position, @Param("item") String item);

    // LB-14, LB-15

    @Select("SELECT id FROM chest WHERE opened_at IS NOT NULL AND delivered = 0 ORDER BY opened_at, seq")
    List<String> undelivered();

    @Select("SELECT item_id FROM reward WHERE chest_id = #{chest} ORDER BY position")
    List<String> rewards(@Param("chest") String chest);

    @Update("UPDATE chest SET delivered = 1 WHERE id = #{id}")
    void markDelivered(@Param("id") String id);

    // LB-30 a LB-38

    /** LB-33: las recompensas que son Pokémon, como pokemon-NNN. */
    @Select("SELECT item_id FROM reward WHERE item_id LIKE 'pokemon-%'")
    List<String> wonPokemon();

    @Select("SELECT count(*) FROM pokemon")
    int pokemonCount();

    @Select("SELECT number, name, genus, description, types, height, weight, sprite FROM pokemon WHERE number = #{number}")
    Pokemon pokemon(@Param("number") int number);

    @Insert("""
            INSERT INTO pokemon (number, name, genus, description, types, height, weight, sprite)
            VALUES (#{number}, #{name}, #{genus}, #{description}, #{types}, #{height}, #{weight}, #{sprite})""")
    void insertPokemon(Pokemon pokemon);

    @Select("""
            SELECT number, name, genus, description, types, height, weight, sprite FROM pokemon
            WHERE delivered = 0 ORDER BY number LIMIT #{limit}""")
    List<Pokemon> undeliveredPokemon(@Param("limit") int limit);

    /** LB-38: se entregan en orden numérico. */
    @Update("UPDATE pokemon SET delivered = 1 WHERE number <= #{last}")
    void markPokemonDelivered(@Param("last") int last);
}
