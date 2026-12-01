package com.agenthub.auth.mapper;

import com.agenthub.auth.entity.PersonalAccessToken;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 个人访问令牌读写，所有查询都带 {@code user_id} 条件保证隔离。
 */
@Mapper
public interface PersonalAccessTokenMapper extends BaseMapper<PersonalAccessToken> {
}
