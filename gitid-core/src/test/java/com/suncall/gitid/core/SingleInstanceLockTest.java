package com.suncall.gitid.core;

import com.suncall.gitid.core.storage.AlreadyRunningException;
import com.suncall.gitid.core.storage.SingleInstanceLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SingleInstanceLockTest {

    @Test
    void rejectsSecondAcquireUntilFirstIsClosed(@TempDir Path tempDir) throws Exception {
        Path lockFile = tempDir.resolve("gitid.lock");

        try (SingleInstanceLock first = SingleInstanceLock.acquire(lockFile)) {
            assertThrows(AlreadyRunningException.class, () -> SingleInstanceLock.acquire(lockFile));
        }

        assertDoesNotThrow(() -> {
            try (SingleInstanceLock second = SingleInstanceLock.acquire(lockFile)) {
                second.lockPath();
            }
        });
    }
}
