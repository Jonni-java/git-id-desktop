package com.suncall.gitid.core.security;

import com.suncall.gitid.core.storage.AppPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Resolves the safest available CredentialVault implementation for the host OS.
 */
public final class CredentialVaultFactory {

    private CredentialVaultFactory() {
    }

    public static CredentialVault createDefault(AppPaths paths) {
        String os = System.getProperty("os.name", "");
        boolean hasMacSecurity = Files.isExecutable(Path.of("/usr/bin/security"));
        boolean hasLinuxSecretTool = LinuxSecretToolVault.isAvailable();
        return createForOs(os, paths, hasMacSecurity, hasLinuxSecretTool);
    }

    public static CredentialVault createForOs(
            String osName,
            AppPaths paths,
            boolean hasMacSecurity,
            boolean hasLinuxSecretTool) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac") && hasMacSecurity) {
            return new MacKeychainVault();
        }
        if (os.contains("win")) {
            return new WindowsCredentialVault();
        }
        if (os.contains("linux") && hasLinuxSecretTool) {
            return new LinuxSecretToolVault();
        }
        return new FileFallbackCredentialVault(paths.fallbackCredentialsFile());
    }
}
