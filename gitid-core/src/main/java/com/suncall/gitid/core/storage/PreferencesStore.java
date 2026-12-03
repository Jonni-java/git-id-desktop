package com.suncall.gitid.core.storage;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.suncall.gitid.core.model.UserPreferences;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Atomic JSON store for non-sensitive UI/UX preferences.
 */
public final class PreferencesStore {

    private static final Logger log = LoggerFactory.getLogger(PreferencesStore.class);

    private final Path preferencesFile;
    private final ObjectMapper mapper;

    public PreferencesStore(Path preferencesFile) {
        this.preferencesFile = preferencesFile.toAbsolutePath().normalize();
        this.mapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    public UserPreferences load() {
        if (!Files.exists(preferencesFile)) {
            return UserPreferences.defaults();
        }
        try {
            UserPreferences loaded = mapper.readValue(preferencesFile.toFile(), UserPreferences.class);
            return loaded != null ? loaded : UserPreferences.defaults();
        } catch (Exception e) {
            log.warn("Failed to parse preferences.json, falling back to defaults: {}", e.getMessage());
            return UserPreferences.defaults();
        }
    }

    public UserPreferences save(UserPreferences prefs) throws IOException {
        UserPreferences normalized = prefs != null ? prefs : UserPreferences.defaults();
        Path parent = preferencesFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tempFile = Files.createTempFile(parent, "preferences.", ".tmp");
        try {
            String json = mapper.writeValueAsString(normalized) + System.lineSeparator();
            Files.writeString(tempFile, json, StandardCharsets.UTF_8);
            moveAtomically(tempFile, preferencesFile);
            return normalized;
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    public UserPreferences reset() throws IOException {
        return save(UserPreferences.defaults());
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
