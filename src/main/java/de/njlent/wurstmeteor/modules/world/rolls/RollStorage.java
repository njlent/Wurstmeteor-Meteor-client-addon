package de.njlent.wurstmeteor.modules.world.rolls;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.Utils;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Remembers the world seed and the positions of all sequences for every server. */
final class RollStorage {
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = MeteorClient.FOLDER.toPath().resolve("wurst-meteor").resolve("rolls.json");

    static final class SequenceData {
        Long seed;
        long next = -1;
        RollSequence.Status status = RollSequence.Status.Unknown;
        List<JsonElement> observations = new ArrayList<>();
        RollTracker.Target target;
    }

    static final class WorldData {
        /** The seed that the player has entered, null if unknown. */
        Long seed;
        Map<String, SequenceData> sequences = new HashMap<>();
    }

    private static Map<String, WorldData> worlds;
    private static int seedVersion;

    private RollStorage() {
    }

    static WorldData currentWorld() {
        if (worlds == null) worlds = load();
        return worlds.computeIfAbsent(Utils.getWorldName(), name -> new WorldData());
    }

    /** Changes whenever somebody sets a new seed, because the modules share it. */
    static int seedVersion() {
        return seedVersion;
    }

    static void setSeed(WorldData world, Long seed) {
        world.seed = seed;
        seedVersion++;
        save();
    }

    private static Map<String, WorldData> load() {
        if (!Files.exists(FILE)) return new HashMap<>();

        try (Reader reader = Files.newBufferedReader(FILE)) {
            Map<String, WorldData> loaded = GSON.fromJson(reader, new TypeToken<HashMap<String, WorldData>>() {}.getType());
            return loaded == null ? new HashMap<>() : loaded;
        } catch (IOException | JsonParseException e) {
            WurstMeteorAddon.LOG.error("Could not read {}", FILE, e);
            return new HashMap<>();
        }
    }

    static void save() {
        if (worlds == null) return;

        try {
            Files.createDirectories(FILE.getParent());
            try (Writer writer = Files.newBufferedWriter(FILE)) {
                GSON.toJson(worlds, writer);
            }
        } catch (IOException e) {
            WurstMeteorAddon.LOG.error("Could not write {}", FILE, e);
        }
    }
}
