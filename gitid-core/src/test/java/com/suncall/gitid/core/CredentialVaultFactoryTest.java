package com.suncall.gitid.core;

import com.suncall.gitid.core.security.CredentialVault;
import com.suncall.gitid.core.security.CredentialVaultFactory;
import com.suncall.gitid.core.security.FileFallbackCredentialVault;
import com.suncall.gitid.core.security.LinuxSecretToolVault;
import com.suncall.gitid.core.security.MacKeychainVault;
import com.suncall.gitid.core.security.WindowsCredentialVault;
import com.suncall.gitid.core.storage.AppPaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CredentialVaultFactoryTest {

    @Test
    void selectsPlatformNativeBackendAndFallsBackExplicitly(@TempDir Path tempDir) {
        AppPaths paths = new AppPaths(tempDir.resolve("data"), tempDir.resolve("ssh/config"));

        CredentialVault mac = CredentialVaultFactory.createForOs("Mac OS X", paths, true, false);
        assertInstanceOf(MacKeychainVault.class, mac);
        assertFalse(mac.isDegradedMode());

        CredentialVault win = CredentialVaultFactory.createForOs("Windows 11", paths, false, false);
        assertInstanceOf(WindowsCredentialVault.class, win);
        assertFalse(win.isDegradedMode());

        CredentialVault linuxNative = CredentialVaultFactory.createForOs("Linux", paths, false, true);
        assertInstanceOf(LinuxSecretToolVault.class, linuxNative);
        assertFalse(linuxNative.isDegradedMode());

        CredentialVault linuxFallback = CredentialVaultFactory.createForOs("Linux", paths, false, false);
        assertInstanceOf(FileFallbackCredentialVault.class, linuxFallback);
        assertTrue(linuxFallback.isDegradedMode());
    }
}
