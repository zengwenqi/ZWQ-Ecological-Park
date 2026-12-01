package com.agenthub.system.mapper;

import com.agenthub.system.entity.SystemAlertSetting;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统告警外部通道配置访问，契约见 05 §12.25。
 */
@Mapper
public interface SystemAlertSettingMapper extends BaseMapper<SystemAlertSetting> {
}
