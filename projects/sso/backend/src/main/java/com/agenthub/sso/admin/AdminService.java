package com.agenthub.sso.admin;

import com.agenthub.sso.common.ApiException;
import com.agenthub.sso.oidc.ClientRegistry;
import com.agenthub.sso.oidc.OidcClient;
import com.agenthub.sso.oidc.SsoGrant;
import com.agenthub.sso.oidc.SsoGrantMapper;
import com.agenthub.sso.oidc.SsoGrantService;
import com.agenthub.sso.oidc.SsoSessionService;
import com.agenthub.sso.user.SsoUser;
import com.agenthub.sso.user.SsoUserMapper;
import com.agenthub.sso.user.SsoUserService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理台业务：账号、接入方审批、授权记录。
 *
 * <p>所有写操作都要求管理员身份，并且禁止管理员把自己降级或停用——
 * 避免把唯一的入口锁死。</p>
 */
@Service
public class AdminService {

    private final SsoUserService users;
    private final SsoUserMapper userMapper;
    private final SsoGrantMapper grantMapper;
    private final SsoGrantService grantService;
    private final ClientRegistry clients;
    private final SsoSessionService sessions;

    public AdminService(SsoUserService users,
                        SsoUserMapper userMapper,
                        SsoGrantMapper grantMapper,
                        SsoGrantService grantService,
                        ClientRegistry clients,
                        SsoSessionService sessions) {
        this.users = users;
        this.userMapper = userMapper;
        this.grantMapper = grantMapper;
        this.grantService = grantService;
        this.clients = clients;
        this.sessions = sessions;
    }

    public record Overview(long users,
                           long activeUsers,
                           long admins,
                           long clients,
                           long pendingClients,
                           long grants,
                           long loginsToday) {
    }

    public record UserRow(String id,
                          String username,
                          String nickname,
                          String email,
                          String role,
                          int status,
                          LocalDateTime lastLoginAt,
                          LocalDateTime createdAt,
                          long grants,
                          long devices) {
    }

    public record ClientRow(String clientId,
                            String name,
                            String homepage,
                            String description,
                            List<String> redirectUris,
                            List<String> postLogoutRedirectUris,
                            boolean enabled,
                            boolean requireGrant,
                            String reviewStatus,
                            String reviewNote,
                            String reviewedBy,
                            LocalDateTime reviewedAt,
                            LocalDateTime createdAt,
                            long grants) {
    }

    public record GrantRow(String userId,
                           String username,
                           String nickname,
                           String clientId,
                           String clientName,
                           String scopes,
                           String grantedBy,
                           String grantedByName,
                           String note,
                           LocalDateTime createdAt,
                           LocalDateTime lastUsedAt) {
    }

    public Map<String, Object> overview() {
        List<SsoUser> all = userMapper.selectList(Wrappers.<SsoUser>lambdaQuery());
        long active = all.stream().filter(SsoUser::active).count();
        long admins = all.stream().filter(user -> "admin".equals(user.getRole())).count();
        LocalDateTime dayStart = LocalDate.now(ZoneOffset.UTC).atStartOfDay();
        long today = all.stream()
                .filter(user -> user.getLastLoginAt() != null && user.getLastLoginAt().isAfter(dayStart))
                .count();
        List<OidcClient> rows = clients.rows();
        long approved = rows.stream()
                .filter(row -> ClientRegistry.REVIEW_APPROVED.equals(row.getReviewStatus()))
                .count();
        long pending = rows.stream()
                .filter(row -> ClientRegistry.REVIEW_PENDING.equals(row.getReviewStatus()))
                .count();
        long grants = grantMapper.selectCount(Wrappers.<SsoGrant>lambdaQuery());
        return Map.of("overview", new Overview(all.size(), active, admins, approved, pending, grants, today));
    }

    public List<UserRow> users(String keyword) {
        List<SsoGrant> grants = grantMapper.selectList(Wrappers.<SsoGrant>lambdaQuery());
        Map<String, Long> grantCount = new LinkedHashMap<>();
        for (SsoGrant grant : grants) {
            grantCount.merge(grant.getUserId(), 1L, Long::sum);
        }
        String query = keyword == null ? "" : keyword.trim().toLowerCase();
        List<SsoUser> rows = userMapper.selectList(Wrappers.<SsoUser>lambdaQuery()
                .orderByDesc(SsoUser::getCreatedAt));
        List<UserRow> result = new ArrayList<>();
        for (SsoUser user : rows) {
            if (!query.isEmpty()) {
                String haystack = (user.getUsername() + " " + safe(user.getNickname()) + " " + safe(user.getEmail()))
                        .toLowerCase();
                if (!haystack.contains(query)) {
                    continue;
                }
            }
            result.add(new UserRow(user.getId(), user.getUsername(), user.displayName(), user.getEmail(),
                    user.getRole(), user.getStatus() == null ? 1 : user.getStatus(),
                    user.getLastLoginAt(), user.getCreatedAt(),
                    grantCount.getOrDefault(user.getId(), 0L),
                    sessions.devices(user.getId(), "").size()));
        }
        return result;
    }

    public UserRow updateUser(String actorId, String userId, String role, Integer status) {
        SsoUser target = users.findById(userId);
        if (target == null) {
            throw ApiException.notFound("账号不存在");
        }
        if (actorId.equals(userId)) {
            if (role != null && !role.equals(target.getRole())) {
                throw ApiException.badRequest("不能修改自己的角色");
            }
            if (status != null && status != 1) {
                throw ApiException.badRequest("不能停用自己的账号");
            }
        }
        SsoUser patch = new SsoUser();
        patch.setId(userId);
        if (role != null) {
            patch.setRole("admin".equals(role) ? "admin" : "user");
        }
        if (status != null) {
            patch.setStatus(status == 1 ? 1 : 0);
        }
        patch.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        userMapper.updateById(patch);
        if (status != null && status != 1) {
            sessions.revokeAll(userId);
        }
        SsoUser updated = users.findById(userId);
        return new UserRow(updated.getId(), updated.getUsername(), updated.displayName(), updated.getEmail(),
                updated.getRole(), updated.getStatus() == null ? 1 : updated.getStatus(),
                updated.getLastLoginAt(), updated.getCreatedAt(),
                grantMapper.selectCount(Wrappers.<SsoGrant>lambdaQuery().eq(SsoGrant::getUserId, userId)),
                sessions.devices(userId, "").size());
    }

    public int kick(String userId) {
        if (users.findById(userId) == null) {
            throw ApiException.notFound("账号不存在");
        }
        return sessions.revokeAll(userId);
    }

    public List<ClientRow> clients() {
        List<SsoGrant> grants = grantMapper.selectList(Wrappers.<SsoGrant>lambdaQuery());
        Map<String, Long> counts = new LinkedHashMap<>();
        for (SsoGrant grant : grants) {
            counts.merge(grant.getClientId(), 1L, Long::sum);
        }
        List<ClientRow> rows = new ArrayList<>();
        for (OidcClient row : clients.rows()) {
            rows.add(new ClientRow(row.getClientId(), row.getName(), row.getHomepage(), row.getDescription(),
                    clients.splitLines(row.getRedirectUris()),                     clients.splitLines(row.getPostLogoutRedirectUris()),
                    row.getEnabled() != null && row.getEnabled() == 1,
                    row.getRequireGrant() == null || row.getRequireGrant() != 0,
                    row.getReviewStatus() == null ? ClientRegistry.REVIEW_APPROVED : row.getReviewStatus(),
                    row.getReviewNote(), row.getReviewedBy(), row.getReviewedAt(), row.getCreatedAt(),
                    counts.getOrDefault(row.getClientId(), 0L)));
        }
        rows.sort(Comparator.comparing(ClientRow::reviewStatus));
        return rows;
    }

    public ClientRow review(String actorId, String clientId, String reviewStatus, String note,
                            Boolean enabled, Boolean requireGrant, String name, String description,
                            String homepage, List<String> redirectUris) {
        OidcClient row = clients.raw(clientId);
        if (row == null) {
            throw ApiException.notFound("接入方不存在");
        }
        if (requireGrant != null) {
            boolean previous = row.getRequireGrant() == null || row.getRequireGrant() != 0;
            row.setRequireGrant(requireGrant ? 1 : 0);
            // 从自助切回管理员授权：清掉自助确认记录，避免旧记录成为绕过管理员授权的后门
            if (requireGrant && !previous) {
                grantService.clearSelfGrants(clientId);
            }
        }
        if (StringUtils.hasText(reviewStatus)) {
            String next = reviewStatus.trim().toLowerCase();
            if (!next.equals(ClientRegistry.REVIEW_APPROVED)
                    && !next.equals(ClientRegistry.REVIEW_REJECTED)
                    && !next.equals(ClientRegistry.REVIEW_PENDING)) {
                throw ApiException.badRequest("审批状态只能是 pending / approved / rejected");
            }
            row.setReviewStatus(next);
            row.setReviewNote(note == null ? null : note.trim());
            row.setReviewedBy(actorId);
            row.setReviewedAt(LocalDateTime.now(ZoneOffset.UTC));
        }
        if (enabled != null) {
            row.setEnabled(enabled ? 1 : 0);
        }
        if (StringUtils.hasText(name)) {
            row.setName(name.trim());
        }
        if (description != null) {
            row.setDescription(description.trim());
        }
        if (homepage != null) {
            row.setHomepage(homepage.trim());
        }
        if (redirectUris != null) {
            List<String> clean = redirectUris.stream()
                    .map(String::trim)
                    .filter(StringUtils::hasText)
                    .toList();
            if (clean.isEmpty()) {
                throw ApiException.badRequest("至少保留一个回调地址");
            }
            for (String uri : clean) {
                if (!uri.startsWith("http://") && !uri.startsWith("https://")) {
                    throw ApiException.badRequest("回调地址必须以 http:// 或 https:// 开头");
                }
            }
            row.setRedirectUris(String.join("\n", clean));
        }
        clients.save(row);
        return clients().stream()
                .filter(item -> item.clientId().equals(clientId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("接入方不存在"));
    }

    public List<GrantRow> grants(String clientId) {
        var query = Wrappers.<SsoGrant>lambdaQuery().orderByDesc(SsoGrant::getLastUsedAt);
        if (StringUtils.hasText(clientId)) {
            query.eq(SsoGrant::getClientId, clientId);
        }
        List<GrantRow> rows = new ArrayList<>();
        for (SsoGrant grant : grantMapper.selectList(query)) {
            rows.add(toGrantRow(grant));
        }
        return rows;
    }

    /**
     * 管理员为用户开通某站点的登录授权。
     *
     * @return true 表示新增授权，false 表示此前已有授权（已续期）
     */
    public boolean grantAccess(String actorId, String userId, String clientId, String note) {
        SsoUser target = users.findById(userId);
        if (target == null) {
            throw ApiException.notFound("账号不存在");
        }
        if (!target.active()) {
            throw ApiException.badRequest("账号已停用，请先启用再开通授权");
        }
        OidcClient client = clients.raw(clientId);
        if (client == null) {
            throw ApiException.notFound("接入方不存在");
        }
        if (!ClientRegistry.REVIEW_APPROVED.equals(client.getReviewStatus() == null
                ? ClientRegistry.REVIEW_APPROVED : client.getReviewStatus())) {
            throw ApiException.badRequest("接入方尚未审批通过，不能开通授权");
        }
        if (client.getEnabled() != null && client.getEnabled() == 0) {
            throw ApiException.badRequest("接入方已停用，不能开通授权");
        }
        boolean created = grantService.grant(userId, clientId, "openid profile email", actorId, note);
        return created;
    }

    private GrantRow toGrantRow(SsoGrant grant) {
        SsoUser user = users.findById(grant.getUserId());
        OidcClient client = clients.raw(grant.getClientId());
        SsoUser operator = "system".equals(grant.getGrantedBy())
                ? null : users.findById(grant.getGrantedBy());
        return new GrantRow(grant.getUserId(),
                user == null ? grant.getUserId() : user.getUsername(),
                user == null ? "" : user.displayName(),
                grant.getClientId(),
                client == null ? grant.getClientId() : client.getName(),
                grant.getScopes(),
                grant.getGrantedBy(),
                operator == null ? "系统" : operator.displayName(),
                grant.getNote(),
                grant.getCreatedAt(), grant.getLastUsedAt());
    }

    public boolean revokeGrant(String userId, String clientId) {
        return grantMapper.delete(Wrappers.<SsoGrant>lambdaQuery()
                .eq(SsoGrant::getUserId, userId)
                .eq(SsoGrant::getClientId, clientId)) > 0;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }
}
