package de.njlent.wurstmeteor.modules.misc.chestsearch;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.Utils;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** All containers that were recorded in a world or on a server. Only for the game thread. */
public final class ContainerStorage {
    private static final Path FOLDER = MeteorClient.FOLDER.toPath().resolve("wurst-meteor").resolve("chest-search");
    private static final long SAVE_DELAY_MS = 3000;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().registerTypeAdapter(BlockPos.class, new PosAdapter().nullSafe()).create();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("Chest Search Writer").factory());

    private static ContainerStorage current;

    private final ClientPacketListener connection;
    private final DynamicOps<JsonElement> ops;
    private final Path file;
    private final List<SavedContainer> containers;
    /** All blocks that belong to a container. Ender chests are not in here, because they all have the same contents. */
    private final Map<String, Map<BlockPos, SavedContainer>> positions = new HashMap<>();

    private CompletableFuture<Void> lastWrite = CompletableFuture.completedFuture(null);
    private boolean dirty;
    private long dirtySince;
    private int version;

    private static final class Data {
        List<SavedContainer> containers;
    }

    private ContainerStorage(ClientPacketListener connection) {
        this.connection = connection;
        ops = connection.registryAccess().createSerializationContext(JsonOps.INSTANCE);

        String world = Utils.getFileWorldName();
        file = FOLDER.resolve((world.isBlank() ? "unknown" : world) + ".json");
        containers = load(file);
        containers.forEach(this::addPositions);
    }

    /** The containers of the current world. Only available while in a world. */
    public static ContainerStorage get() {
        // Every login has its own registries, which the items depend on.
        ClientPacketListener connection = mc.getConnection();
        if (current == null || current.connection != connection) {
            flush();
            current = new ContainerStorage(connection);
        }
        return current;
    }

    /** Saves everything and waits until it's done. */
    public static void flush() {
        if (current == null) return;
        current.save();
        current.lastWrite.join();
    }

    DynamicOps<JsonElement> ops() {
        return ops;
    }

    public List<SavedContainer> containers() {
        return Collections.unmodifiableList(containers);
    }

    /** Changes with every change of the containers. */
    public int version() {
        return version;
    }

    public SavedContainer at(String dimension, BlockPos pos) {
        Map<BlockPos, SavedContainer> inDimension = positions.get(dimension);
        return inDimension == null ? null : inDimension.get(pos);
    }

    public SavedContainer enderChest() {
        for (SavedContainer container : containers) {
            if (container.kind() == SavedContainer.Kind.EnderChest) return container;
        }
        return null;
    }

    /** Adds a container or updates the one that is already saved there. */
    SavedContainer put(SavedContainer scanned) {
        SavedContainer known = find(scanned);
        if (known != null) {
            removePositions(known);
            known.dimension = scanned.dimension;
            known.setBlock(scanned.block());
            known.min = scanned.min;
            known.max = scanned.max;
            known.pos = scanned.pos;
            known.slots = scanned.slots;
            known.title = scanned.title;
            known.lastSeen = scanned.lastSeen;
            known.items = scanned.items;
            known.selectedSlots.removeIf(slot -> slot >= scanned.slots);
        } else {
            known = scanned;
            containers.add(known);
        }

        // A double chest replaces the two single ones it was made of.
        for (SavedContainer other : overlapping(known)) remove(other);
        addPositions(known);
        changed();
        return known;
    }

    /** The saved container that a scanned one belongs to. */
    SavedContainer find(SavedContainer scanned) {
        if (scanned.kind() == SavedContainer.Kind.EnderChest) return enderChest();
        Set<SavedContainer> overlapping = overlapping(scanned);
        return overlapping.isEmpty() ? null : overlapping.iterator().next();
    }

    private Set<SavedContainer> overlapping(SavedContainer container) {
        Set<SavedContainer> overlapping = new LinkedHashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(container.min, container.max)) {
            SavedContainer other = at(container.dimension, pos);
            if (other != null && other != container) overlapping.add(other);
        }
        return overlapping;
    }

    public void remove(SavedContainer container) {
        containers.remove(container);
        removePositions(container);
        changed();
    }

    public void clear() {
        containers.clear();
        positions.clear();
        changed();
    }

    /** Removes containers nearby that don't exist anymore. */
    public List<SavedContainer> removeMissing(int radius) {
        String dimension = currentDimension();
        List<SavedContainer> missing = new ArrayList<>();
        for (SavedContainer container : containers) {
            if (container.kind() == SavedContainer.Kind.EnderChest || !container.dimension.equals(dimension)) continue;
            if (container.box().distanceToSqr(mc.player.position()) <= (double) radius * radius && isMissing(container)) missing.add(container);
        }
        missing.forEach(this::remove);
        return missing;
    }

    private static boolean isMissing(SavedContainer container) {
        for (BlockPos pos : BlockPos.betweenClosed(container.min, container.max)) {
            if (!isLoaded(pos) || container.matches(mc.level.getBlockState(pos))) return false;
        }
        return true;
    }

    static boolean isLoaded(BlockPos pos) {
        return mc.level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static String currentDimension() {
        return mc.level.dimension().identifier().toString();
    }

    private void addPositions(SavedContainer container) {
        if (container.kind() == SavedContainer.Kind.EnderChest) return;
        Map<BlockPos, SavedContainer> inDimension = positions.computeIfAbsent(container.dimension, dimension -> new HashMap<>());
        for (BlockPos pos : BlockPos.betweenClosed(container.min, container.max)) inDimension.put(pos.immutable(), container);
    }

    private void removePositions(SavedContainer container) {
        Map<BlockPos, SavedContainer> inDimension = positions.get(container.dimension);
        if (inDimension == null) return;
        for (BlockPos pos : BlockPos.betweenClosed(container.min, container.max)) inDimension.remove(pos, container);
    }

    /** Has to be called after changing a container. */
    public void changed() {
        version++;
        if (!dirty) dirtySince = System.currentTimeMillis();
        dirty = true;
    }

    public void saveIfDue() {
        if (dirty && System.currentTimeMillis() - dirtySince >= SAVE_DELAY_MS) save();
    }

    public void save() {
        if (!dirty) return;
        dirty = false;

        Data data = new Data();
        data.containers = containers.stream().map(SavedContainer::copy).toList();
        lastWrite = CompletableFuture.runAsync(() -> write(file, data), WRITER);
    }

    private static List<SavedContainer> load(Path file) {
        if (!Files.exists(file)) return new ArrayList<>();

        try (Reader reader = Files.newBufferedReader(file)) {
            Data data = GSON.fromJson(reader, Data.class);
            if (data == null || data.containers == null) return new ArrayList<>();

            List<SavedContainer> containers = new ArrayList<>(data.containers);
            containers.removeIf(container -> container == null || !container.isValid());
            return containers;
        } catch (IOException | JsonParseException e) {
            WurstMeteorAddon.LOG.error("Could not read {}", file, e);
        }

        // Keep the file instead of overwriting it with an empty one.
        try {
            Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            WurstMeteorAddon.LOG.error("Could not rename {}", file, e);
        }
        return new ArrayList<>();
    }

    private static void write(Path file, Data data) {
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(temporary)) {
                GSON.toJson(data, writer);
            }
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | JsonParseException e) {
            WurstMeteorAddon.LOG.error("Could not write {}", file, e);
        }
    }

    private static final class PosAdapter extends TypeAdapter<BlockPos> {
        @Override
        public void write(JsonWriter out, BlockPos pos) throws IOException {
            out.beginArray().value(pos.getX()).value(pos.getY()).value(pos.getZ()).endArray();
        }

        @Override
        public BlockPos read(JsonReader in) throws IOException {
            in.beginArray();
            BlockPos pos = new BlockPos(in.nextInt(), in.nextInt(), in.nextInt());
            in.endArray();
            return pos;
        }
    }
}
