package com.suncall.gitid.core.model;

/**
 * Runtime environment probe result reported by the headless core.
 */
public record EnvironmentSummary(
        String osName,
        String osArch,
        String javaVersion,
        String gitVersion,
        String sshVersion,
        String dataDir,
        String credentialBackend,
        boolean credentialDegradedMode,
        boolean osSupported,
        boolean liquidGlassNative,
        String osCompatibilityNote,
        int schemaVersion,
        int snapshotCount
) {
}
