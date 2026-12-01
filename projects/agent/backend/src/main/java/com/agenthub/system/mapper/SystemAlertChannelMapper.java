package com.agenthub.system.mapper;

import com.agenthub.system.entity.SystemAlertChannel;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统告警通道，契约见 05 §12.27。
 */
@Mapper
public interface SystemAlertChannelMapper extends BaseMapper<SystemAlertChannel> {
}
