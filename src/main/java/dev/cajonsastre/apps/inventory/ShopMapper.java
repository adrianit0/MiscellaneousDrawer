package dev.cajonsastre.apps.inventory;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** Los tokens, los cofres sin abrir y lo que falta de cada rareza (specs/requisitos/inventory.md, «Datos»). */
public interface ShopMapper {

    /** Los tokens que dio un día. */
    record Day(String day, int tokens) {
    }

    /** Un cofre sin abrir. */
    record Chest(long seq, String id, String kind) {
    }

    /** Cuántos cofres sin abrir hay de un tipo. */
    record KindCount(String kind, int count) {
    }

    // IN-30, IN-34

    @Select("SELECT value FROM meta WHERE key = #{key}")
    String meta(@Param("key") String key);

    @Insert("INSERT OR IGNORE INTO meta (key, value) VALUES (#{key}, #{value})")
    void putMetaOnce(@Param("key") String key, @Param("value") String value);

    /** IN-34: la fecha de inicio solo se adelanta. */
    @Update("UPDATE meta SET value = min(value, #{day}) WHERE key = 'started_on'")
    void startNotAfter(@Param("day") String day);

    // IN-31, IN-33

    /** IN-31: nunca quita ninguno. */
    @Insert("""
            INSERT INTO day_tokens (day, tokens) VALUES (#{day}, #{tokens})
            ON CONFLICT (day) DO UPDATE SET tokens = max(tokens, excluded.tokens)""")
    void saveDay(@Param("day") String day, @Param("tokens") int tokens);

    @Select("SELECT coalesce(sum(tokens), 0) FROM day_tokens WHERE day <= #{lastDay}")
    int earned(@Param("lastDay") String lastDay);

    @Select("SELECT day, tokens FROM day_tokens WHERE day > #{lastDay} AND tokens > 0 ORDER BY day")
    List<Day> locked(@Param("lastDay") String lastDay);

    @Select("SELECT CAST(value AS INTEGER) FROM meta WHERE key = 'tokens_spent'")
    int spent();

    @Update("UPDATE meta SET value = CAST(value AS INTEGER) + #{count} WHERE key = 'tokens_spent'")
    void spend(@Param("count") int count);

    // IN-42, IN-43

    /** IN-42: cuántos de una rareza faltan, de los que hay en la Pokédex. */
    @Select("""
            SELECT count(*) FROM pokedex_entry e WHERE e.rarity = #{rarity}
              AND NOT EXISTS (SELECT 1 FROM caught_pokemon c WHERE c.number = e.number)""")
    int missing(@Param("rarity") String rarity);

    @Select("SELECT count(*) FROM pokedex_entry")
    int entries();

    @Select("SELECT kind, count(*) AS count FROM chest GROUP BY kind")
    List<KindCount> unopened();

    @Insert("INSERT INTO chest (id, kind) VALUES (#{id}, #{kind})")
    void insertChest(@Param("id") String id, @Param("kind") String kind);

    /** IN-01: uno que ya se abrió. */
    @Delete("DELETE FROM chest WHERE id = #{id}")
    void removeChest(@Param("id") String id);

    @Select("SELECT seq, id, kind FROM chest WHERE sent = 0 ORDER BY seq LIMIT #{limit}")
    List<Chest> unsent(@Param("limit") int limit);

    /** IN-43: se envían en orden. */
    @Update("UPDATE chest SET sent = 1 WHERE seq <= #{last}")
    void markSent(@Param("last") long last);
}
