package com.suncall.gitid.core.update;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight semantic version parser and comparator (strips optional leading 'v' and '-SNAPSHOT' suffixes).
 */
public record SemVer(int major, int minor, int patch) implements Comparable<SemVer> {

    private static final Pattern VERSION_PATTERN = Pattern.compile("^[vV]?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?.*$");

    public static SemVer parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return new SemVer(0, 0, 0);
        }
        Matcher m = VERSION_PATTERN.matcher(raw.trim());
        if (!m.matches()) {
            throw new IllegalArgumentException("无法解析版本号: " + raw);
        }
        int maj = Integer.parseInt(m.group(1));
        int min = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
        int pat = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
        return new SemVer(maj, min, pat);
    }

    public boolean isLessThan(SemVer other) {
        return compareTo(other) < 0;
    }

    public boolean isGreaterThan(SemVer other) {
        return compareTo(other) > 0;
    }

    public String formatted() {
        return major + "." + minor + "." + patch;
    }

    @Override
    public int compareTo(SemVer other) {
        int c = Integer.compare(this.major, other.major);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(this.minor, other.minor);
        if (c != 0) {
            return c;
        }
        return Integer.compare(this.patch, other.patch);
    }
}
