package dev.cajonsastre.apps.worklog;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** Los registros de «Registrar trabajo» (RT-10, RT-11, specs/requisitos/worklog.md, «Datos»). */
public interface EntryMapper {

    /** Un registro tal como se guarda. */
    record Row(long id, String ticket, String timeSpent, String workDate, String comment, String status,
               String message, String runningSince, String createdAt, String updatedAt) {
    }

    String COLUMNS = "id, ticket, time_spent AS timeSpent, work_date AS workDate, comment, status, message, "
            + "running_since AS runningSince, created_at AS createdAt, updated_at AS updatedAt";

    @Select("SELECT " + COLUMNS + " FROM entry ORDER BY id DESC LIMIT #{limit}")
    List<Row> latest(@Param("limit") int limit);

    @Select("SELECT " + COLUMNS + " FROM entry WHERE id = #{id}")
    Row find(@Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM entry WHERE status = #{status} ORDER BY id")
    List<Row> withStatus(@Param("status") String status);

    @Insert("INSERT INTO entry (ticket, time_spent, work_date, comment, status, created_at, updated_at) "
            + "VALUES (#{ticket}, #{timeSpent}, #{workDate}, #{comment}, 'pending', #{at}, #{at})")
    void insert(@Param("ticket") String ticket, @Param("timeSpent") String timeSpent,
                @Param("workDate") String workDate, @Param("comment") String comment, @Param("at") String at);

    @Select("SELECT last_insert_rowid()")
    long lastId();

    @Update("UPDATE entry SET status = #{status}, message = #{message}, running_since = #{runningSince}, "
            + "updated_at = #{at} WHERE id = #{id}")
    int setStatus(@Param("id") long id, @Param("status") String status, @Param("message") String message,
                  @Param("runningSince") String runningSince, @Param("at") String at);

    @Delete("DELETE FROM entry WHERE id = #{id}")
    int delete(@Param("id") long id);
}
