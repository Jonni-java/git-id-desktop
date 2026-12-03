package com.suncall.gitid.core.security;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

/**
 * Windows Credential Manager backend via JNA Advapi32 (CredWriteW / CredReadW / CredDeleteW).
 */
public final class WindowsCredentialVault implements CredentialVault {

    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_LOCAL_MACHINE = 2;
    private static final String TARGET_PREFIX = "GitID:";

    @Override
    public void put(String ref, char[] secret) {
        validateRef(ref);
        byte[] secretBytes = new String(secret).getBytes(StandardCharsets.UTF_16LE);
        Memory blob = new Memory(Math.max(secretBytes.length, 2));
        if (secretBytes.length > 0) {
            blob.write(0, secretBytes, 0, secretBytes.length);
        }
        try {
            CREDENTIAL cred = new CREDENTIAL();
            cred.Type = CRED_TYPE_GENERIC;
            cred.TargetName = new WString(TARGET_PREFIX + ref);
            cred.CredentialBlobSize = secretBytes.length;
            cred.CredentialBlob = blob;
            cred.Persist = CRED_PERSIST_LOCAL_MACHINE;
            cred.UserName = new WString(ref);
            if (!Advapi32Ext.INSTANCE.CredWriteW(cred, 0)) {
                throw new IllegalStateException("Windows Credential Manager 写入失败，错误码=" + Native.getLastError());
            }
        } finally {
            Arrays.fill(secretBytes, (byte) 0);
            blob.clear();
        }
    }

    @Override
    public Optional<char[]> get(String ref) {
        validateRef(ref);
        PointerByReference pCred = new PointerByReference();
        if (!Advapi32Ext.INSTANCE.CredReadW(new WString(TARGET_PREFIX + ref), CRED_TYPE_GENERIC, 0, pCred)) {
            return Optional.empty();
        }
        Pointer ptr = pCred.getValue();
        if (ptr == null) {
            return Optional.empty();
        }
        try {
            CREDENTIAL cred = new CREDENTIAL(ptr);
            cred.read();
            if (cred.CredentialBlob == null || cred.CredentialBlobSize <= 0) {
                return Optional.of(new char[0]);
            }
            byte[] raw = cred.CredentialBlob.getByteArray(0, cred.CredentialBlobSize);
            String text = new String(raw, StandardCharsets.UTF_16LE);
            Arrays.fill(raw, (byte) 0);
            return Optional.of(text.toCharArray());
        } finally {
            Advapi32Ext.INSTANCE.CredFree(ptr);
        }
    }

    @Override
    public void delete(String ref) {
        validateRef(ref);
        Advapi32Ext.INSTANCE.CredDeleteW(new WString(TARGET_PREFIX + ref), CRED_TYPE_GENERIC, 0);
    }

    @Override
    public boolean isDegradedMode() {
        return false;
    }

    @Override
    public String backendName() {
        return "Windows Credential Manager";
    }

    private static void validateRef(String ref) {
        if (ref == null || ref.isBlank()) {
            throw new IllegalArgumentException("Invalid credential reference");
        }
    }

    public interface Advapi32Ext extends StdCallLibrary {
        Advapi32Ext INSTANCE = Native.load("Advapi32", Advapi32Ext.class, W32APIOptions.DEFAULT_OPTIONS);

        boolean CredWriteW(CREDENTIAL credential, int flags);

        boolean CredReadW(WString targetName, int type, int flags, PointerByReference credential);

        boolean CredDeleteW(WString targetName, int type, int flags);

        void CredFree(Pointer buffer);
    }

    @Structure.FieldOrder({
            "Flags", "Type", "TargetName", "Comment", "LastWritten",
            "CredentialBlobSize", "CredentialBlob", "Persist",
            "AttributeCount", "Attributes", "TargetAlias", "UserName"
    })
    public static class CREDENTIAL extends Structure {
        public int Flags;
        public int Type;
        public WString TargetName;
        public WString Comment;
        public long LastWritten;
        public int CredentialBlobSize;
        public Pointer CredentialBlob;
        public int Persist;
        public int AttributeCount;
        public Pointer Attributes;
        public WString TargetAlias;
        public WString UserName;

        public CREDENTIAL() {
            super();
        }

        public CREDENTIAL(Pointer p) {
            super(p);
        }
    }
}
