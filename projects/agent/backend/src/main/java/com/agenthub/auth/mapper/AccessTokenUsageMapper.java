package com.agenthub.auth.mapper;

import com.agenthub.auth.entity.AccessTokenUsage;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 个人访问令牌调用记录读写。
 */
@Mapper
public interface AccessTokenUsageMapper extends BaseMapper<AccessTokenUsage> {
}
