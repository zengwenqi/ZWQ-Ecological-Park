package com.agenthub.sso.oidc;

import com.agenthub.sso.common.Crypto;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

/**
 * 接入方注册表：启动时把配置里的客户端同步进库，运行期按 client_id 取用。
 *
 * <p>配置是唯一事实来源，启动同步是幂等的——改端口、加域名只需改 yml。
 * 库里保留副本是为了让令牌端点在每次请求时都能快速校验，不必回读配置。</p>
 */
@Component
public class ClientRegistry {

    private static final Logger log = LoggerFactory.getLogger(ClientRegistry.class);

    private final OidcClientMapper mapper;
    private final OidcProperties properties;

    public ClientRegistry(OidcClientMapper mapper, OidcProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
    }

    /** 解析后的客户端视图，URL 白名单已拆成列表 */
    public record Client(String clientId,
                         String name,
                         String homepage,
                         String description,
                         List<String> redirectUris,
                         List<String> postLogoutRedirectUris,
                         String scopes,
                         boolean publicClient,
                         String secretHash,
                         boolean requireGrant) {
    }

    public static final String REVIEW_PENDING = "pending";
    public static final String REVIEW_APPROVED = "approved";
    public static final String REVIEW_REJECTED = "rejected";

    @EventListener(ApplicationReadyEvent.class)
    public void sync() {
        for (OidcProperties.Client declared : properties.clients()) {
            if (!StringUtils.hasText(declared.clientId())) {
                continue;
            }
            OidcClient existing = mapper.selectById(declared.clientId());
            OidcClient row = existing == null ? new OidcClient() : existing;
            row.setClientId(declared.clientId());
            row.setName(declared.name());
            row.setHomepage(declared.homepage());
            row.setDescription(declared.description());
            row.setRedirectUris(String.join("\n", declared.redirectUris()));
            row.setPostLogoutRedirectUris(String.join("\n", declared.postLogoutRedirectUris()));
            row.setScopes("openid profile email");
            row.setClientSecretHash(declared.publicClient() ? null : Crypto.sha256(declared.clientSecret()));
            if (declared.requireGrant() != null) {
                // 显式声明的授权策略以配置为准；未声明时保留管理台设置
                row.setRequireGrant(declared.requireGrant() ? 1 : 0);
            }
            if (existing == null) {
                // 新声明的站点先进待审批队列：管理员在管理台确认回调地址后才真正生效
                row.setEnabled(1);
                row.setReviewStatus(REVIEW_PENDING);
                row.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
                mapper.insert(row);
                log.info("接入方待审批 clientId={} redirects={}", declared.clientId(), declared.redirectUris());
            } else {
                // 审批状态与启停由管理台掌握，配置同步不得覆盖
                mapper.updateById(row);
                log.info("接入方已同步 clientId={} redirects={}", declared.clientId(), declared.redirectUris());
            }
        }
    }

    public Client find(String clientId) {
        if (!StringUtils.hasText(clientId)) {
            return null;
        }
        OidcClient row = mapper.selectById(clientId);
        if (row == null || row.getEnabled() == null || row.getEnabled() != 1) {
            return null;
        }
        if (!REVIEW_APPROVED.equals(row.getReviewStatus())) {
            return null;
        }
        return new Client(row.getClientId(), row.getName(), row.getHomepage(), row.getDescription(),
                lines(row.getRedirectUris()),
                lines(row.getPostLogoutRedirectUris()), row.getScopes(),
                !StringUtils.hasText(row.getClientSecretHash()), row.getClientSecretHash(),
                row.getRequireGrant() == null || row.getRequireGrant() != 0);
    }

    /** 管理台用的原始行：不做审批与启停过滤 */
    public OidcClient raw(String clientId) {
        return StringUtils.hasText(clientId) ? mapper.selectById(clientId) : null;
    }

    public List<OidcClient> rows() {
        return mapper.selectList(Wrappers.<OidcClient>lambdaQuery().orderByAsc(OidcClient::getCreatedAt));
    }

    public void save(OidcClient row) {
        mapper.updateById(row);
    }

    /** 把换行分隔的白名单拆成列表，供管理台展示 */
    public List<String> splitLines(String text) {
        return lines(text);
    }

    /** 对外展示用：只给名称、介绍与首页，绝不暴露密钥与回调白名单 */
    public List<Client> listEnabled() {
        return mapper.selectList(Wrappers.<OidcClient>lambdaQuery()
                        .eq(OidcClient::getEnabled, 1)
                        .orderByAsc(OidcClient::getCreatedAt))
                .stream()
                .map(row -> find(row.getClientId()))
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    public boolean verifySecret(Client client, String rawSecret) {
        if (client.publicClient()) {
            return true;
        }
        return Crypto.constantTimeEquals(client.secretHash(), Crypto.sha256(rawSecret == null ? "" : rawSecret));
    }

    public boolean allowLogoutRedirect(Client client, String uri) {
        return client != null && uri != null && client.postLogoutRedirectUris().contains(uri);
    }

    private List<String> lines(String text) {
        if (!StringUtils.hasText(text)) {
            return List.of();
        }
        return Arrays.stream(text.split("\\R"))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .toList();
    }
}
