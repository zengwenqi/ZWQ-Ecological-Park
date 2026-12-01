package com.agenthub.tool.service;

import com.agenthub.auth.security.AuthPrincipal;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.tool.entity.ToolPermission;
import com.agenthub.tool.mapper.ToolPermissionMapper;
import com.agenthub.user.entity.Role;
import com.agenthub.user.mapper.RoleMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 工具授权解析：用户级 &gt; 角色级 &gt; 默认拒绝，见 05 §4.4。
 */
@Service
public class ToolAccessService {

    private final ToolPermissionMapper permissionMapper;
    private final RoleMapper roleMapper;

    public ToolAccessService(ToolPermissionMapper permissionMapper, RoleMapper roleMapper) {
        this.permissionMapper = permissionMapper;
        this.roleMapper = roleMapper;
    }

    public void requireAdmin(AuthPrincipal principal) {
        if (!isAdmin(principal.role())) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
    }

    public boolean isAdmin(String role) {
        return "admin".equalsIgnoreCase(role);
    }

    /**
     * 载入某用户在指定服务上的用户级与角色级规则，供批量判定工具是否可用。
     */
    public Rules rules(String userId, String roleCode, String serverId) {
        List<ToolPermission> userRules = permissionMapper.selectList(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getSubjectType, ToolPermission.SUBJECT_USER)
                .eq(ToolPermission::getSubjectId, userId)
                .eq(ToolPermission::getServerId, serverId));
        String roleId = roleId(roleCode);
        List<ToolPermission> roleRules = roleId == null ? List.of()
                : permissionMapper.selectList(Wrappers.<ToolPermission>lambdaQuery()
                .eq(ToolPermission::getSubjectType, ToolPermission.SUBJECT_ROLE)
                .eq(ToolPermission::getSubjectId, roleId)
                .eq(ToolPermission::getServerId, serverId));
        return new Rules(userRules, roleRules);
    }

    public boolean isAuthorized(String userId, String roleCode, String serverId, String toolName) {
        return rules(userId, roleCode, serverId).allows(toolName);
    }

    public String roleId(String roleCode) {
        if (roleCode == null || roleCode.isBlank()) {
            return null;
        }
        Role role = roleMapper.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, roleCode));
        return role == null ? null : role.getId();
    }

    /**
     * 同一层内精确工具名优先于 {@code *}，与契约解析顺序一致。
     */
    public record Rules(List<ToolPermission> userRules, List<ToolPermission> roleRules) {

        public boolean allows(String toolName) {
            Boolean decision = decide(userRules, toolName);
            if (decision == null) {
                decision = decide(roleRules, toolName);
            }
            return Boolean.TRUE.equals(decision);
        }

        private Boolean decide(List<ToolPermission> rules, String toolName) {
            Boolean wildcard = null;
            for (ToolPermission rule : rules) {
                if (toolName.equals(rule.getToolName())) {
                    return Boolean.TRUE.equals(rule.getAllowed());
                }
                if (ToolPermission.ALL_TOOLS.equals(rule.getToolName())) {
                    wildcard = Boolean.TRUE.equals(rule.getAllowed());
                }
            }
            return wildcard;
        }
    }
}
