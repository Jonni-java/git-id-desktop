package com.suncall.gitid.core;

import com.suncall.gitid.core.storage.OsCompatibility;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OsCompatibilityTest {

    @Test
    void acceptsWindows10And11AndRejectsWindows7And8() {
        var win11 = OsCompatibility.evaluate("Windows 11", "10.0", "amd64");
        assertTrue(win11.supported());
        assertFalse(win11.liquidGlassNative());

        var win10 = OsCompatibility.evaluate("Windows 10", "10.0", "amd64");
        assertTrue(win10.supported());

        var win7 = OsCompatibility.evaluate("Windows 7", "6.1", "amd64");
        assertFalse(win7.supported());
        assertTrue(win7.summary().contains("Windows 10 / Windows 11"));

        var win8 = OsCompatibility.evaluate("Windows 8.1", "6.3", "amd64");
        assertFalse(win8.supported());
    }

    @Test
    void acceptsMacOs12PlusWithGracefulGlassFlagAndRejectsMacOs11() {
        var mac12 = OsCompatibility.evaluate("Mac OS X", "12.6.8", "x86_64");
        assertTrue(mac12.supported());
        assertFalse(mac12.liquidGlassNative());

        var mac26 = OsCompatibility.evaluate("Mac OS X", "26.0", "aarch64");
        assertTrue(mac26.supported());
        assertTrue(mac26.liquidGlassNative());

        var mac11 = OsCompatibility.evaluate("Mac OS X", "11.7.10", "x86_64");
        assertFalse(mac11.supported());
        assertTrue(mac11.summary().contains("macOS 12"));
    }

    @Test
    void acceptsLinux() {
        var linux = OsCompatibility.evaluate("Linux", "6.8.0", "amd64");
        assertTrue(linux.supported());
    }
}
