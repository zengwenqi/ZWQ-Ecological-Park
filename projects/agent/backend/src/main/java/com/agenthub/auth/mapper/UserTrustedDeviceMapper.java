package com.agenthub.auth.mapper;

import com.agenthub.auth.entity.UserTrustedDevice;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/** 用户信任设备表访问器，硬删除（撤销即删行）。 */
@Mapper
public interface UserTrustedDeviceMapper extends BaseMapper<UserTrustedDevice> {
}
