package com.agenthub.knowledge.mapper;

import com.agenthub.knowledge.entity.IngestTask;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface IngestTaskMapper extends BaseMapper<IngestTask> {

    /**
     * 在事务内锁定任务行，确保切片写入与取消/删除互斥。
     *
     * @return 当前状态；行不存在时返回 null
     */
    @Select("SELECT status FROM ingest_task WHERE id = #{id} FOR UPDATE")
    String selectStatusForUpdate(@Param("id") String id);
}
