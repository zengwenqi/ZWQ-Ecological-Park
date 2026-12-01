package com.agenthub.model.mapper;

import com.agenthub.model.entity.ModelConfig;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 自定义大模型配置。
 */
@Mapper
public interface ModelConfigMapper extends BaseMapper<ModelConfig> {
}
