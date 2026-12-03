package com.suncall.gitid.core.model;

/**
 * Redacted audit event persisted in SQLite.
 */
public record AuditEventRecord(
        long id,
        String timestamp,
        String action,
        String account,
        String repo,
        String remote,
        String result,
        String source
) {
}
