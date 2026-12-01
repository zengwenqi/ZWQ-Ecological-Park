package com.agenthub.announcement.mapper;

import com.agenthub.announcement.entity.SystemAnnouncement;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统公告读写。
 */
@Mapper
public interface SystemAnnouncementMapper extends BaseMapper<SystemAnnouncement> {
}
