package com.suncall.gitid.core.platform;

import com.suncall.gitid.core.account.AccountService;
import com.suncall.gitid.core.model.AccountRecord;
import com.suncall.gitid.core.model.PlatformType;
import com.suncall.gitid.core.verify.IdentityVerifier;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Registry of pluggable platform clients with optional per-platform API base overrides (P1-04).
 */
public final class PlatformClientRegistry {

    private final Map<PlatformType, PlatformClient> clients = new EnumMap<>(PlatformType.class);
    private final Map<PlatformType, String> apiBaseOverrides = new EnumMap<>(PlatformType.class);

    public PlatformClientRegistry() {
        register(new GitHubPlatformClient());
        register(new GitLabPlatformClient());
        register(new GiteePlatformClient());
        register(new GitCodePlatformClient());
        register(new GiteaPlatformClient());
    }

    public void register(PlatformClient client) {
        clients.put(client.platform(), client);
    }

    public void setApiBaseOverride(PlatformType platform, String apiBaseUrl) {
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            apiBaseOverrides.remove(platform);
        } else {
            apiBaseOverrides.put(platform, apiBaseUrl.trim());
        }
    }

    public String resolveApiBaseOverride(PlatformType platform) {
        return apiBaseOverrides.get(platform);
    }

    public PlatformClient clientFor(PlatformType platform) {
        PlatformClient client = clients.get(platform);
        if (client == null) {
            throw new IllegalArgumentException("未注册平台适配器: " + platform);
        }
        return client;
    }

    public IdentityVerifier.ApiUserProbe createApiUserProbe(AccountService accountService) {
        return (AccountRecord account) -> {
            Optional<char[]> maybeToken;
            try {
                maybeToken = accountService.loadToken(account.id());
            } catch (SQLException e) {
                throw new IOException("读取账号令牌失败: " + account.id(), e);
            }
            if (maybeToken.isEmpty()) {
                return Optional.empty();
            }
            char[] token = maybeToken.get();
            try {
                String apiBase = apiBaseOverrides.getOrDefault(
                        account.platform(),
                        RepoCoordinate.defaultApiBaseUrl(account.platform(), account.platform().defaultHost()));
                return clientFor(account.platform())
                        .fetchCurrentUser(apiBase, token)
                        .map(PlatformModels.PlatformUser::username);
            } finally {
                Arrays.fill(token, '\0');
            }
        };
    }
}
