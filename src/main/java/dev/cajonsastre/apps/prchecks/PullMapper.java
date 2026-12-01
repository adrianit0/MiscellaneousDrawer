package dev.cajonsastre.apps.prchecks;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** La base de «Seguimiento de PR» (SP-11, specs/requisitos/prchecks.md, «Datos»). */
public interface PullMapper {

    /** Un PR tal como se guarda, con el estado de sus cinco comprobaciones (SP-20). */
    record Row(long id, String repository, long number, String title, String sourceBranch, String destinationBranch,
               String link, String createdOn, String state, String closedAt, String autoReview, String sonar,
               String manualReview, String qa, String demo) {
    }

    String COLUMNS = "id, repository, number, title, source_branch AS sourceBranch, "
            + "destination_branch AS destinationBranch, link, created_on AS createdOn, state, closed_at AS closedAt, "
            + "auto_review AS autoReview, sonar, manual_review AS manualReview, qa, demo";

    /** SP-30: del más antiguo al más reciente. */
    @Select("SELECT " + COLUMNS + " FROM pull WHERE state = 'OPEN' ORDER BY created_on, id")
    List<Row> open();

    /** SP-30: del cierre más reciente al más antiguo. */
    @Select("SELECT " + COLUMNS + " FROM pull WHERE state <> 'OPEN' ORDER BY closed_at DESC, id DESC")
    List<Row> closed();

    @Select("SELECT " + COLUMNS + " FROM pull WHERE id = #{id}")
    Row find(@Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM pull WHERE repository = #{repository} AND number = #{number}")
    Row findByNumber(@Param("repository") String repository, @Param("number") long number);

    /** SP-11: uno nuevo, con sus comprobaciones en «No hecho». */
    @Insert("""
            INSERT INTO pull (repository, number, title, source_branch, destination_branch, link, created_on, state,
                              first_seen)
            VALUES (#{repository}, #{number}, #{title}, #{source}, #{destination}, #{link}, #{createdOn}, 'OPEN', #{at})""")
    void insert(@Param("repository") String repository, @Param("number") long number, @Param("title") String title,
                @Param("source") String source, @Param("destination") String destination, @Param("link") String link,
                @Param("createdOn") String createdOn, @Param("at") String at);

    /** SP-11: sus datos al día, y abierto otra vez si estaba en el historial; las marcas no se tocan. */
    @Update("""
            UPDATE pull SET title = #{title}, source_branch = #{source}, destination_branch = #{destination},
                            link = #{link}, created_on = #{createdOn}, state = 'OPEN', closed_at = NULL
            WHERE id = #{id}""")
    void refresh(@Param("id") long id, @Param("title") String title, @Param("source") String source,
                 @Param("destination") String destination, @Param("link") String link,
                 @Param("createdOn") String createdOn);

    /** SP-07, SP-12: al historial. */
    @Update("UPDATE pull SET state = #{state}, closed_at = #{at} WHERE id = #{id}")
    void close(@Param("id") long id, @Param("state") String state, @Param("at") String at);

    /** SP-21: column es una de las cinco de {@link Checks}, nunca un texto del usuario. */
    @Update("UPDATE pull SET ${column} = #{status} WHERE id = #{id}")
    int setCheck(@Param("id") long id, @Param("column") String column, @Param("status") String status);

    /** SP-31 */
    @Delete("DELETE FROM pull WHERE id = #{id} AND state <> 'OPEN'")
    int deleteClosed(@Param("id") long id);

    /** SP-31 */
    @Delete("DELETE FROM pull WHERE state <> 'OPEN'")
    int clearClosed();
}
