package com.agenthub.usage.mapper;

import com.agenthub.usage.entity.UsageDaily;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 用量日汇总查询，契约见 05 §4.8、§6.4。
 */
@Mapper
public interface UsageDailyMapper extends BaseMapper<UsageDaily> {

    /**
     * 按东八区自然日从消息版本明细聚合，日期由调用方换算为 UTC 半开区间。
     */
    @Select("""
            SELECT m.user_id AS userId, mv.route AS route, COALESCE(mv.model, '') AS model,
                   COUNT(*) AS requestCount,
                   SUM(CASE WHEN m.status = 'completed' THEN 1 ELSE 0 END) AS successCount,
                   COALESCE(SUM(mv.tokens_in), 0) AS inputTokens,
                   COALESCE(SUM(mv.tokens_out), 0) AS outputTokens
            FROM message_version mv
            JOIN message m ON mv.message_id = m.id
            WHERE m.role = 'assistant' AND m.deleted = 0
              AND mv.created_at >= #{start} AND mv.created_at < #{end}
            GROUP BY m.user_id, mv.route, mv.model
            """)
    List<UsageRows.Aggregate> aggregate(@Param("start") LocalDateTime start,
                                        @Param("end") LocalDateTime end);

    @Delete("DELETE FROM usage_daily WHERE stat_date = #{statDate}")
    int deleteByDate(@Param("statDate") LocalDate statDate);

    @Select("SELECT COUNT(*) FROM usage_daily WHERE stat_date = #{statDate}")
    int countByDate(@Param("statDate") LocalDate statDate);

    @Select("""
            <script>
            SELECT COALESCE(SUM(request_count), 0) AS requestCount,
                   COALESCE(SUM(success_count), 0) AS successCount,
                   COALESCE(SUM(input_tokens), 0) AS inputTokens,
                   COALESCE(SUM(output_tokens), 0) AS outputTokens,
                   COALESCE(SUM(cost_amount), 0) AS costAmount
            FROM usage_daily
            WHERE stat_date BETWEEN #{from} AND #{to}
            <if test="userId != null"> AND user_id = #{userId} </if>
            </script>
            """)
    UsageRows.Total total(@Param("from") LocalDate from,
                          @Param("to") LocalDate to,
                          @Param("userId") String userId);

    @Select("""
            <script>
            SELECT COUNT(DISTINCT user_id) FROM usage_daily
            WHERE stat_date BETWEEN #{from} AND #{to}
            <if test="userId != null"> AND user_id = #{userId} </if>
            </script>
            """)
    int distinctUsers(@Param("from") LocalDate from,
                      @Param("to") LocalDate to,
                      @Param("userId") String userId);

    @Select("""
            <script>
            SELECT DATE_FORMAT(stat_date, '%Y-%m-%d') AS statDate, model,
                   COALESCE(SUM(input_tokens), 0) AS inputTokens,
                   COALESCE(SUM(output_tokens), 0) AS outputTokens,
                   COALESCE(SUM(cost_amount), 0) AS costAmount
            FROM usage_daily
            WHERE stat_date BETWEEN #{from} AND #{to}
            <if test="userId != null"> AND user_id = #{userId} </if>
            <if test="model != null"> AND model = #{model} </if>
            GROUP BY stat_date, model
            ORDER BY stat_date, model
            </script>
            """)
    List<UsageRows.DateCost> costRows(@Param("from") LocalDate from,
                                      @Param("to") LocalDate to,
                                      @Param("userId") String userId,
                                      @Param("model") String model);

    /**
     * 汇总尚未生成时（如服务刚启动）回源明细，保证看板当日数据可用。
     */
    @Select("""
            <script>
            SELECT COALESCE(SUM(mv.tokens_in + mv.tokens_out), 0)
            FROM message_version mv
            JOIN message m ON mv.message_id = m.id
            WHERE m.role = 'assistant' AND m.deleted = 0
              AND mv.created_at >= #{start} AND mv.created_at &lt; #{end}
            <if test="userId != null"> AND m.user_id = #{userId} </if>
            </script>
            """)
    Long detailTokens(@Param("start") LocalDateTime start,
                      @Param("end") LocalDateTime end,
                      @Param("userId") String userId);

    @Select("""
            <script>
            SELECT COUNT(*) FROM message_version mv
            JOIN message m ON mv.message_id = m.id
            WHERE m.role = 'assistant' AND m.deleted = 0
              AND mv.created_at >= #{start} AND mv.created_at &lt; #{end}
            <if test="userId != null"> AND m.user_id = #{userId} </if>
            </script>
            """)
    long detailRequests(@Param("start") LocalDateTime start,
                        @Param("end") LocalDateTime end,
                        @Param("userId") String userId);
}
