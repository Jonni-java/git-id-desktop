package com.suncall.gitid.core.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/**
 * Prevents multiple GitID Desktop processes from racing on the same data directory.
 */
public final class SingleInstanceLock implements AutoCloseable {

    private final Path lockPath;
    private final FileChannel channel;
    private final FileLock lock;
    private boolean closed;

    private SingleInstanceLock(Path lockPath, FileChannel channel, FileLock lock) {
        this.lockPath = lockPath;
        this.channel = channel;
        this.lock = lock;
    }

    public static SingleInstanceLock acquire(Path lockPath) throws IOException {
        Path parent = lockPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        FileChannel ch = FileChannel.open(lockPath,
                StandardOpenOption.CREATE,
                StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        try {
            FileLock fileLock = ch.tryLock();
            if (fileLock == null) {
                ch.close();
                throw new AlreadyRunningException("GitID Desktop 已在运行中，请勿重复打开同一数据目录: " + lockPath);
            }
            ch.truncate(0);
            String payload = "pid=" + ProcessHandle.current().pid() + ",acquiredAt=" + Instant.now() + "\n";
            ch.write(ByteBuffer.wrap(payload.getBytes(StandardCharsets.UTF_8)));
            ch.force(true);
            return new SingleInstanceLock(lockPath, ch, fileLock);
        } catch (OverlappingFileLockException e) {
            ch.close();
            throw new AlreadyRunningException("当前进程内已持有单实例锁，无法重复启动: " + lockPath);
        } catch (IOException e) {
            ch.close();
            throw e;
        }
    }

    public Path lockPath() {
        return lockPath;
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            if (lock.isValid()) {
                lock.release();
            }
        } finally {
            channel.close();
        }
    }
}
