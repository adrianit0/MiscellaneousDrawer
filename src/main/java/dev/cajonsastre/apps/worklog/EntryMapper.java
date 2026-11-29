package dev.cajonsastre.apps.worklog;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** Los registros y los lotes de «Registrar trabajo» (RT-10, RT-11, RT-17, specs/requisitos/worklog.md, «Datos»). */
public interface EntryMapper {

    /** Un registro tal como se guarda. */
    record Row(long id, Long batchId, String ticket, String timeSpent, String workDate, String comment, String status,
               String message, String runningSince, String createdAt, String updatedAt) {
    }

    String COLUMNS = "id, batch_id AS batchId, ticket, time_spent AS timeSpent, work_date AS workDate, comment, status, message, "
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

    /** RT-17: un registro de un lote. */
    @Insert("INSERT INTO entry (batch_id, ticket, time_spent, work_date, comment, status, created_at, updated_at) "
            + "VALUES (#{batchId}, #{ticket}, #{timeSpent}, #{workDate}, #{comment}, 'pending', #{at}, #{at})")
    void insertInBatch(@Param("batchId") long batchId, @Param("ticket") String ticket, @Param("timeSpent") String timeSpent,
                       @Param("workDate") String workDate, @Param("comment") String comment, @Param("at") String at);

    @Select("SELECT " + COLUMNS + " FROM entry WHERE batch_id = #{batchId} ORDER BY id")
    List<Row> ofBatch(@Param("batchId") long batchId);

    @Insert("INSERT INTO batch (created_at) VALUES (#{at})")
    void insertBatch(@Param("at") String at);

    @Select("SELECT count(*) FROM batch WHERE id = #{id}")
    int batchExists(@Param("id") long id);

    /** RT-19: 1 si este cambio marca el lote como notificado; 0 si ya lo estaba. */
    @Update("UPDATE batch SET notified = 1 WHERE id = #{id} AND notified = 0")
    int markNotified(@Param("id") long id);

    @Select("SELECT last_insert_rowid()")
    long lastId();

    @Update("UPDATE entry SET status = #{status}, message = #{message}, running_since = #{runningSince}, "
            + "updated_at = #{at} WHERE id = #{id}")
    int setStatus(@Param("id") long id, @Param("status") String status, @Param("message") String message,
                  @Param("runningSince") String runningSince, @Param("at") String at);

    @Delete("DELETE FROM entry WHERE id = #{id}")
    int delete(@Param("id") long id);
}
