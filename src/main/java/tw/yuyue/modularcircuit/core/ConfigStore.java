package tw.yuyue.modularcircuit.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

final class ConfigStore {
    private final Path file;
    private final Path backup;
    private boolean writable = true;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    ConfigStore(Path file) {
        this.file = file.toAbsolutePath();
        backup = this.file.resolveSibling(file.getFileName() + ".bak");
    }

    private JsonObject read(Path source) throws IOException {
        JsonObject data = JsonParser.parseString(Files.readString(source)).getAsJsonObject();
        JsonElement version = data.get("schemaVersion");
        if (version != null && !"1".equals(version.toString())) {
            writable = false;
            throw new IOException("Unsupported schema version in " + source);
        }
        return data;
    }

    JsonObject load(Consumer<Exception> error) {
        try {
            if (Files.exists(file)) {
                try {
                    return read(file);
                } catch (RuntimeException malformed) {
                    Files.move(file, file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis()));
                    error.accept(malformed);
                }
            }
            if (Files.exists(backup)) return read(backup);
        } catch (Exception failure) {
            writable = false;
            error.accept(failure);
        }
        return new JsonObject();
    }

    boolean exists() { return Files.exists(file); }

    void save(JsonObject data) throws IOException {
        if (!writable) return;
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "config-", ".tmp");
        try {
            Files.writeString(temp, gson.toJson(data));
            if (Files.exists(file)) Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
