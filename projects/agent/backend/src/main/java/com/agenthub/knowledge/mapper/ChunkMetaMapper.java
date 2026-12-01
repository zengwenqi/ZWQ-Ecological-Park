package com.agenthub.knowledge.mapper;

import com.agenthub.knowledge.entity.ChunkMeta;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ChunkMetaMapper extends BaseMapper<ChunkMeta> {

    /**
     * 存量兜底：删除文档时若并发解析线程晚于清理动作提交，可能留下残留切片。
     * 返回受影响的知识库 ID，便于随后刷新统计。
     */
    @Select("""
            SELECT DISTINCT c.kb_id FROM chunk_meta c
            JOIN document d ON c.doc_id = d.id
            WHERE d.deleted = 1
            """)
    List<String> findKbIdsWithDeletedDocChunks();

    @Delete("""
            DELETE c FROM chunk_meta c
            JOIN document d ON c.doc_id = d.id
            WHERE d.deleted = 1
            """)
    int purgeChunksOfDeletedDocuments();
}
