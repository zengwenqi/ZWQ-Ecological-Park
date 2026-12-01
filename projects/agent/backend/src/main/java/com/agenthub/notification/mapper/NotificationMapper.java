package com.agenthub.notification.mapper;

import com.agenthub.notification.entity.Notification;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 站内通知读写，查询全部带 {@code user_id} 条件保证数据隔离。
 */
@Mapper
public interface NotificationMapper extends BaseMapper<Notification> {
}
