package com.agenthub.auth.mapper;

import com.agenthub.auth.entity.PasswordResetToken;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 密码重置令牌存储，表结构见 V9 迁移。
 */
@Mapper
public interface PasswordResetTokenMapper extends BaseMapper<PasswordResetToken> {

    /**
     * 清理过期令牌，避免表无限增长。
     */
    @Delete("DELETE FROM password_reset_token WHERE expires_at < #{before}")
    int deleteExpired(@Param("before") LocalDateTime before);
}
