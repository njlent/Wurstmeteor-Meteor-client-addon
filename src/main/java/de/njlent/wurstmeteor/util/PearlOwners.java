package de.njlent.wurstmeteor.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mojang.authlib.GameProfile;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.Utils;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Finds out who threw an ender pearl. The server only sends the owner's entity id, which is useless for players that were
 * never in range. Since pearls leave and join together with their owner, their timing can be used instead.
 */
public class PearlOwners {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = MeteorClient.FOLDER.toPath().resolve("wurst-meteor").resolve("pearl-owners.json");
    private static final int MAX_SAVED_PER_SERVER = 500;
    private static final long MATCH_WINDOW_MS = 100;
    // Joining sends the whole player list and all loaded pearls at once, which says nothing about who owns them.
    private static final long LOGIN_GRACE_MS = 3000;

    public record Owner(UUID uuid, String name, boolean inferred) {
    }

    private record SpawnedPearl(UUID uuid, int ownerEntityId) {
    }

    private record PlayerEvent(UUID player, boolean joined, long time) {
    }

    private record PearlEvent(UUID pearl, boolean spawned, long time) {
    }

    private final Map<Integer, SpawnedPearl> pearls = new HashMap<>();
    private final Map<Integer, UUID> playerIds = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Owner> owners = new HashMap<>();
    private final List<PlayerEvent> playerEvents = new ArrayList<>();
    private final List<PearlEvent> pearlEvents = new ArrayList<>();
    private long loginTime;

    private Map<String, LinkedHashMap<UUID, Owner>> saved;
    private boolean dirty;

    /** Picks up everything that was sent before the tracking started. */
    public void start() {
        if (MeteorClient.mc.level == null || MeteorClient.mc.getConnection() == null) return;

        for (PlayerInfo info : MeteorClient.mc.getConnection().getOnlinePlayers()) names.put(info.getProfile().id(), info.getProfile().name());
        for (Entity entity : MeteorClient.mc.level.entitiesForRendering()) {
            if (entity.getType() == EntityTypes.ENDER_PEARL) pearls.put(entity.getId(), new SpawnedPearl(entity.getUUID(), 0));
        }
    }

    /** Can be called from any thread. */
    public void onPacket(Packet<?> packet) {
        if (!(packet instanceof ClientboundAddEntityPacket || packet instanceof ClientboundRemoveEntitiesPacket
            || packet instanceof ClientboundPlayerInfoUpdatePacket || packet instanceof ClientboundPlayerInfoRemovePacket
            || packet instanceof ClientboundLoginPacket)) return;

        long time = System.currentTimeMillis();
        MeteorClient.mc.execute(() -> handle(packet, time));
    }

    private void handle(Packet<?> packet, long time) {
        switch (packet) {
            case ClientboundLoginPacket ignored -> {
                clear();
                loginTime = time;
            }
            case ClientboundAddEntityPacket add when add.getType() == EntityTypes.PLAYER -> playerIds.put(add.getId(), add.getUUID());
            case ClientboundAddEntityPacket add when add.getType() == EntityTypes.ENDER_PEARL -> {
                pearls.put(add.getId(), new SpawnedPearl(add.getUUID(), add.getData()));
                pearlEvents.add(new PearlEvent(add.getUUID(), true, time));
            }
            case ClientboundRemoveEntitiesPacket remove -> {
                for (int id : remove.entityIds()) {
                    SpawnedPearl pearl = pearls.remove(id);
                    if (pearl != null) pearlEvents.add(new PearlEvent(pearl.uuid(), false, time));
                }
            }
            case ClientboundPlayerInfoUpdatePacket update -> {
                for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.newEntries()) {
                    if (entry.profile() == null) continue;
                    names.put(entry.profileId(), entry.profile().name());
                    playerEvents.add(new PlayerEvent(entry.profileId(), true, time));
                }
            }
            case ClientboundPlayerInfoRemovePacket remove -> {
                for (UUID player : remove.profileIds()) playerEvents.add(new PlayerEvent(player, false, time));
            }
            default -> {
            }
        }
    }

    public void tick() {
        long now = System.currentTimeMillis();

        // Wait until everything that could belong to the event has arrived.
        pearlEvents.removeIf(event -> {
            if (now - event.time() <= MATCH_WINDOW_MS) return false;
            infer(event);
            return true;
        });
        playerEvents.removeIf(event -> now - event.time() > MATCH_WINDOW_MS * 3);
    }

    private void infer(PearlEvent event) {
        if (event.time() - loginTime < LOGIN_GRACE_MS || owners.containsKey(event.pearl())) return;

        UUID match = null;
        for (PlayerEvent playerEvent : playerEvents) {
            if (playerEvent.joined() != event.spawned() || Math.abs(playerEvent.time() - event.time()) > MATCH_WINDOW_MS) continue;
            if (match != null && !match.equals(playerEvent.player())) return;
            match = playerEvent.player();
        }
        if (match != null) owners.put(event.pearl(), new Owner(match, nameOf(match), true));
    }

    /** Returns the owner that the last {@link #resolve} call found, or null if the owner is unknown. */
    public Owner get(Entity pearl, boolean allowInferred) {
        Owner owner = owners.get(pearl.getUUID());
        return owner != null && owner.inferred() && !allowInferred ? null : owner;
    }

    public void resolve(Entity pearl) {
        Owner known = owners.get(pearl.getUUID());
        if (known != null && !known.inferred()) return;

        UUID player = findOwner(pearl);
        if (player != null) known = new Owner(player, nameOf(player), false);
        else if (known == null) known = savedOnServer().get(pearl.getUUID());
        if (known != null) owners.put(pearl.getUUID(), known);
    }

    private UUID findOwner(Entity pearl) {
        // Only set if the owner was in range when the pearl appeared.
        if (pearl instanceof Projectile projectile && projectile.getOwner() instanceof Player player) return player.getUUID();

        SpawnedPearl spawned = pearls.get(pearl.getId());
        if (spawned == null || spawned.ownerEntityId() == 0) return null;
        if (MeteorClient.mc.level.getEntity(spawned.ownerEntityId()) instanceof Player player) return player.getUUID();
        return playerIds.get(spawned.ownerEntityId());
    }

    private String nameOf(UUID player) {
        PlayerInfo info = MeteorClient.mc.getConnection() == null ? null : MeteorClient.mc.getConnection().getPlayerInfo(player);
        if (info != null) return info.getProfile().name();

        Player entity = MeteorClient.mc.level == null ? null : MeteorClient.mc.level.getPlayerByUUID(player);
        GameProfile profile = entity == null ? null : entity.getGameProfile();
        return profile != null ? profile.name() : names.getOrDefault(player, player.toString().substring(0, 8));
    }

    /** Remembers the owner of a pearl for the next time we visit this server. */
    public void save(UUID pearl, Owner owner) {
        Map<UUID, Owner> server = savedOnServer();
        if (owner.equals(server.get(pearl))) return;

        server.put(pearl, owner);
        while (server.size() > MAX_SAVED_PER_SERVER) server.remove(server.keySet().iterator().next());
        dirty = true;
    }

    private Map<UUID, Owner> savedOnServer() {
        if (saved == null) load();
        return saved.computeIfAbsent(Utils.getWorldName(), server -> new LinkedHashMap<>());
    }

    private void load() {
        saved = new HashMap<>();
        if (!Files.exists(FILE)) return;

        try (Reader reader = Files.newBufferedReader(FILE)) {
            Map<String, LinkedHashMap<UUID, Owner>> loaded = GSON.fromJson(reader, new TypeToken<Map<String, LinkedHashMap<UUID, Owner>>>() {}.getType());
            if (loaded != null) saved.putAll(loaded);
        } catch (IOException | JsonParseException e) {
            MeteorClient.LOG.error("Could not read {}", FILE, e);
        }
    }

    public void writeFile() {
        if (!dirty) return;
        dirty = false;

        try {
            Files.createDirectories(FILE.getParent());
            try (Writer writer = Files.newBufferedWriter(FILE)) {
                GSON.toJson(saved, writer);
            }
        } catch (IOException e) {
            MeteorClient.LOG.error("Could not write {}", FILE, e);
        }
    }

    public void clear() {
        writeFile();
        pearls.clear();
        playerIds.clear();
        names.clear();
        owners.clear();
        playerEvents.clear();
        pearlEvents.clear();
    }
}
