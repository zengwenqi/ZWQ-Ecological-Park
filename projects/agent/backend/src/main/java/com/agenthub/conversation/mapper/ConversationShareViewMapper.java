package com.agenthub.conversation.mapper;

import com.agenthub.conversation.entity.ConversationShareView;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 分享访问明细查询，契约见 05 §12.24。
 */
@Mapper
public interface ConversationShareViewMapper extends BaseMapper<ConversationShareView> {

    /** 独立访客数：按访客指纹去重。 */
    @Select("SELECT COUNT(DISTINCT visitor) FROM conversation_share_view WHERE share_id = #{shareId}")
    long distinctVisitors(@Param("shareId") String shareId);

    /** 区间内按自然日聚合，日期以数据库 UTC 会话时区为准。 */
    @Select("""
            SELECT DATE_FORMAT(viewed_at, '%Y-%m-%d') AS day,
                   COUNT(*) AS views,
                   COUNT(DISTINCT visitor) AS visitors
            FROM conversation_share_view
            WHERE share_id = #{shareId} AND viewed_at >= #{since}
            GROUP BY DATE_FORMAT(viewed_at, '%Y-%m-%d')
            ORDER BY day
            """)
    List<ShareViewRows.Daily> daily(@Param("shareId") String shareId,
                                    @Param("since") LocalDateTime since);

    /** 按来源页原始值聚合，域名归一与占比在服务层计算。 */
    @Select("""
            SELECT COALESCE(referer, '') AS source, COUNT(*) AS views
            FROM conversation_share_view
            WHERE share_id = #{shareId}
            GROUP BY COALESCE(referer, '')
            ORDER BY views DESC
            """)
    List<ShareViewRows.Source> sources(@Param("shareId") String shareId);

    /** P-1：区间内按「自然日 + 来源页」聚合，域名归一与补 0 在服务层完成。 */
    @Select("""
            SELECT DATE_FORMAT(viewed_at, '%Y-%m-%d') AS day,
                   COALESCE(referer, '') AS source,
                   COUNT(*) AS views
            FROM conversation_share_view
            WHERE share_id = #{shareId} AND viewed_at >= #{since}
            GROUP BY DATE_FORMAT(viewed_at, '%Y-%m-%d'), COALESCE(referer, '')
            ORDER BY day
            """)
    List<ShareViewRows.SourceDaily> sourceDaily(@Param("shareId") String shareId,
                                                @Param("since") LocalDateTime since);
}
