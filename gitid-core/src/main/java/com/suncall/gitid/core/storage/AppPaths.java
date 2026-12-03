package com.suncall.gitid.core.storage;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Cross-platform application directory resolver with zero hardcoded personal paths.
 */
public final class AppPaths {

    public static final String ENV_DATA_DIR = "GITID_DATA_DIR";

    private final Path dataDir;
    private final Path sshConfigPath;

    public AppPaths(Path dataDir) {
        this(dataDir, defaultSshConfigPath());
    }

    public AppPaths(Path dataDir, Path sshConfigPath) {
        this.dataDir = dataDir.toAbsolutePath().normalize();
        this.sshConfigPath = sshConfigPath.toAbsolutePath().normalize();
    }

    public static AppPaths resolveDefault() {
        String override = System.getenv(ENV_DATA_DIR);
        if (override != null && !override.isBlank()) {
            return new AppPaths(Path.of(override));
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", ".");
        Path baseDir;
        if (os.contains("mac")) {
            baseDir = Path.of(home, "Library", "Application Support", "GitID");
        } else if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            baseDir = (appData != null && !appData.isBlank())
                    ? Path.of(appData, "GitID")
                    : Path.of(home, "AppData", "Roaming", "GitID");
        } else {
            String xdg = System.getenv("XDG_DATA_HOME");
            baseDir = (xdg != null && !xdg.isBlank())
                    ? Path.of(xdg, "gitid")
                    : Path.of(home, ".local", "share", "gitid");
        }
        return new AppPaths(baseDir, defaultSshConfigPath());
    }

    private static Path defaultSshConfigPath() {
        String home = System.getProperty("user.home", ".");
        return Path.of(home, ".ssh", "config");
    }

    public Path dataDir() {
        return dataDir;
    }

    public Path databaseFile() {
        return dataDir.resolve("gitid.db");
    }

    public Path preferencesFile() {
        return dataDir.resolve("preferences.json");
    }

    public Path lockFile() {
        return dataDir.resolve("gitid.lock");
    }

    public Path snapshotsDir() {
        return dataDir.resolve("snapshots");
    }

    public Path locksDir() {
        return dataDir.resolve("locks");
    }

    public Path fallbackCredentialsFile() {
        return dataDir.resolve("credentials-fallback.json");
    }

    public Path sshConfigPath() {
        return sshConfigPath;
    }

    public Path sshDir() {
        return sshConfigPath.getParent() != null
                ? sshConfigPath.getParent()
                : dataDir.resolve("ssh");
    }

    public Path knownHostsPath() {
        return sshDir().resolve("known_hosts");
    }

    public Path keysDir() {
        return dataDir.resolve("keys");
    }
}
