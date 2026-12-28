package de.njlent.wurstmeteor.modules.misc.chestsearch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Reads the loot that the SeedMapper mod has exported and compares it with real chests. Not for the game thread. */
public final class SeedMapperLoot {
    private static final int PARENT_FOLDERS = 4;

    private record Chest(String dimension, Map<String, Integer> items) {
    }

    private Path loadedFile;
    private FileTime loadedTime;
    private Map<BlockPos, Chest> chests = Map.of();

    /** Compares item counts by id. Returns null if there's no data about the position. */
    public synchronized Boolean matches(String folder, String server, String dimension, List<BlockPos> positions, Map<String, Integer> actual) throws IOException {
        Path file = findFile(folder, server);
        if (file == null) return null;
        load(file);

        Map<String, Integer> expected = new HashMap<>();
        boolean known = false;
        for (BlockPos pos : positions) {
            Chest chest = chests.get(pos);
            if (chest == null || chest.dimension != null && !chest.dimension.equals(dimension)) continue;
            known = true;
            chest.items.forEach((item, count) -> expected.merge(item, count, Integer::sum));
        }
        return known ? expected.equals(actual) : null;
    }

    private void load(Path file) throws IOException {
        FileTime time = Files.getLastModifiedTime(file);
        if (file.equals(loadedFile) && time.equals(loadedTime)) return;

        Map<BlockPos, Chest> loaded = new HashMap<>();
        try (Reader reader = Files.newBufferedReader(file)) {
            if (JsonParser.parseReader(reader) instanceof JsonObject root) {
                String dimension = root.has("dimension") ? normalizeDimension(root.get("dimension").getAsString()) : null;
                JsonArray structures = root.getAsJsonArray("structures");
                if (structures != null) {
                    for (JsonElement structure : structures) addChest(loaded, structure.getAsJsonObject(), dimension);
                } else if (root.has("items")) {
                    addChest(loaded, root, dimension);
                }
            }
        } catch (IllegalStateException | ClassCastException | NumberFormatException | UnsupportedOperationException e) {
            throw new IOException("Unknown format: " + file, e);
        }

        chests = loaded;
        loadedFile = file;
        loadedTime = time;
    }

    private static void addChest(Map<BlockPos, Chest> chests, JsonObject json, String dimension) {
        if (json.has("dimension")) dimension = normalizeDimension(json.get("dimension").getAsString());

        Map<String, Integer> items = new HashMap<>();
        if (json.has("items")) {
            for (JsonElement element : json.getAsJsonArray("items")) {
                JsonObject item = element.getAsJsonObject();
                String key = item.has("itemId") ? "itemId" : "id";
                if (!item.has(key)) continue;
                String id = item.get(key).getAsString();
                items.merge(id.contains(":") ? id : "minecraft:" + id, item.has("count") ? item.get("count").getAsInt() : 1, Integer::sum);
            }
        }
        chests.put(new BlockPos(coordinate(json, "x"), coordinate(json, "y"), coordinate(json, "z")), new Chest(dimension, items));
    }

    private static int coordinate(JsonObject json, String name) {
        return json.has(name) ? json.get(name).getAsInt() : 0;
    }

    /** Returns null for exports with several dimensions. */
    private static String normalizeDimension(String dimension) {
        String name = dimension.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "");
        return switch (name) {
            case "", "mixed" -> null;
            case "nether" -> "minecraft:the_nether";
            case "end" -> "minecraft:the_end";
            default -> name.contains(":") ? name : "minecraft:" + name;
        };
    }

    /** The newest export for the server, or the newest one of all if none has its name. */
    private static Path findFile(String customFolder, String server) throws IOException {
        Path folder = customFolder.isBlank() ? findFolder() : parse(customFolder.trim());
        if (folder == null || !Files.isDirectory(folder)) return null;

        List<Path> files;
        try (Stream<Path> stream = Files.list(folder)) {
            files = stream.filter(file -> file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")).toList();
        }

        List<String> names = List.of(serverId(server), serverId(server.split(":", 2)[0]));
        List<Path> matching = files.stream().filter(file -> {
            String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
            return names.stream().anyMatch(id -> name.startsWith(id) || name.contains(id + "_"));
        }).toList();
        return (matching.isEmpty() ? files : matching).stream().max((a, b) -> Long.compare(a.toFile().lastModified(), b.toFile().lastModified())).orElse(null);
    }

    private static String serverId(String server) {
        String id = server.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("_+", "_").replaceAll("^[-_]+|[-_]+$", "");
        return id.isBlank() ? "local" : id.toLowerCase(Locale.ROOT);
    }

    private static Path findFolder() throws IOException {
        Set<Path> roots = new LinkedHashSet<>();
        Path folder = mc.gameDirectory.toPath().toAbsolutePath().normalize();
        for (int i = 0; folder != null && i <= PARENT_FOLDERS; i++, folder = folder.getParent()) roots.add(folder);
        for (String base : new String[]{System.getProperty("user.home"), System.getenv("APPDATA")}) {
            Path path = base == null ? null : parse(base);
            if (path != null) roots.add(path.resolve(".minecraft"));
        }

        for (Path root : roots) {
            for (Path base : List.of(root, root.resolve("minecraft"), root.resolve(".minecraft"))) {
                for (Path candidate : subfolders(base)) {
                    if (candidate.getFileName().toString().equalsIgnoreCase("seedmapper") && Files.isDirectory(candidate.resolve("loot"))) return candidate.resolve("loot");
                }
            }
        }
        return null;
    }

    private static List<Path> subfolders(Path folder) {
        if (!Files.isDirectory(folder)) return List.of();
        try (Stream<Path> stream = Files.list(folder)) {
            return new ArrayList<>(stream.filter(Files::isDirectory).toList());
        } catch (IOException e) {
            // Parent folders of the game aren't always readable.
            return List.of();
        }
    }

    private static Path parse(String path) {
        try {
            return Path.of(path);
        } catch (InvalidPathException e) {
            return null;
        }
    }
}
