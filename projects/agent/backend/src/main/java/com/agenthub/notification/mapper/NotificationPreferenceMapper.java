package com.agenthub.notification.mapper;

import com.agenthub.notification.entity.NotificationPreference;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 通知偏好读写，查询均按 {@code user_id} 隔离。
 */
@Mapper
public interface NotificationPreferenceMapper extends BaseMapper<NotificationPreference> {
}
