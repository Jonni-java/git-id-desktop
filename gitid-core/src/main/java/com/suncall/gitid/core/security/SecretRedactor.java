package com.suncall.gitid.core.security;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Redacts personal access tokens, private keys, and embedded credentials from logs and error text.
 */
public final class SecretRedactor {

    private static final String MASK = "[REDACTED]";

    private static final List<ReplacementRule> RULES = List.of(
            new ReplacementRule(
                    Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"),
                    "-----BEGIN PRIVATE KEY-----\n" + MASK + "\n-----END PRIVATE KEY-----"),
            new ReplacementRule(
                    Pattern.compile("(gh[pousr]_[A-Za-z0-9]{10,}|github_pat_[A-Za-z0-9_]{16,})"),
                    MASK),
            new ReplacementRule(
                    Pattern.compile("glpat-[A-Za-z0-9_\\-]{10,}"),
                    MASK),
            new ReplacementRule(
                    Pattern.compile("(?i)(Authorization\\s*[:=]\\s*(?:Bearer|token|Basic)\\s+)([^\\s,;\"']+)"),
                    "$1" + MASK),
            new ReplacementRule(
                    Pattern.compile("(?i)(Bearer\\s+)([A-Za-z0-9._\\-]{8,})"),
                    "$1" + MASK),
            new ReplacementRule(
                    Pattern.compile("(https?://[^/:\\s@]+:)([^@\\s]+)(@)"),
                    "$1***$3"),
            new ReplacementRule(
                    Pattern.compile("(?i)((?:token|password|passwd|secret|passphrase|api_key|access_token)\\s*[:=]\\s*[\"']?)([^\\s,;\"'&]+)"),
                    "$1" + MASK)
    );

    private SecretRedactor() {
    }

    public static String redact(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String result = raw;
        for (ReplacementRule rule : RULES) {
            result = rule.pattern().matcher(result).replaceAll(rule.replacement());
        }
        return result;
    }

    public static String redactThrowable(Throwable throwable) {
        if (throwable == null) {
            return "";
        }
        String msg = throwable.getMessage();
        return throwable.getClass().getSimpleName() + (msg != null ? ": " + redact(msg) : "");
    }

    private record ReplacementRule(Pattern pattern, String replacement) {
    }
}
