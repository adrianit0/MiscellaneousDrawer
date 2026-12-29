package dev.cajonsastre.apps.inventory;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** La base de «Inventario» (specs/requisitos/inventory.md, «Datos»). */
public interface ItemMapper {

    /** Un objeto con su cantidad, como sale por la API. */
    record Item(String id, String name, String rarity, int count, String firstAt, String lastAt) {
    }

    /** IN-10: los que quedan. */
    @Select("SELECT id, name, rarity, count, first_at AS firstAt, last_at AS lastAt FROM item WHERE count > 0")
    List<Item> all();

    /** IN-02 */
    @Select("SELECT count(*) FROM received_chest WHERE chest_id = #{chest}")
    int received(@Param("chest") String chest);

    @Insert("INSERT INTO received_chest (chest_id, received_at) VALUES (#{chest}, #{at})")
    void receive(@Param("chest") String chest, @Param("at") String at);

    /** IN-01, IN-03, IN-44: suma count y toma el nombre y la rareza de la última vez. */
    @Insert("""
            INSERT INTO item (id, name, rarity, count, first_at, last_at)
              VALUES (#{id}, #{name}, #{rarity}, #{count}, #{at}, #{at})
            ON CONFLICT (id) DO UPDATE SET name = excluded.name, rarity = excluded.rarity, count = count + excluded.count,
              last_at = excluded.last_at""")
    void add(@Param("id") String id, @Param("name") String name, @Param("rarity") String rarity,
             @Param("count") int count, @Param("at") String at);

    /** IN-40: gasta count; falla si no hay tantos. */
    default void take(String id, int count) {
        if (subtract(id, count) != 1) {
            throw new IllegalStateException("No hay " + count + " de " + id);
        }
    }

    @Update("UPDATE item SET count = count - #{count} WHERE id = #{id} AND count >= #{count}")
    int subtract(@Param("id") String id, @Param("count") int count);
}
