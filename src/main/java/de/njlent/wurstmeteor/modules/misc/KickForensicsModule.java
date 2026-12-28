package de.njlent.wurstmeteor.modules.misc;

import com.google.gson.Gson;
import com.mojang.blaze3d.Blaze3D;
import com.mojang.serialization.JsonOps;
import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WHorizontalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.render.MeteorToast;
import meteordevelopment.meteorclient.utils.world.TickRate;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Keeps the last few seconds of packets and player state and writes them to a file when the server kicks you. */
public class KickForensicsModule extends Module {
    private static final Path FILE = MeteorClient.FOLDER.toPath().resolve("wurst-meteor").resolve("kick-forensics.log");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    private static final int MAX_DETAIL_LENGTH = 300;
    // Packets are recorded as long as their cadence matters, even if the report window is shorter.
    private static final long CADENCE_WINDOW_MS = 60_000;

    private record PacketEntry(long time, boolean sent, Packet<?> packet, String name, String details, boolean movement, boolean flight) {
    }

    private record StateEntry(long time, int tick, Vec3 pos, Vec3 velocity, boolean onGround, float yaw, float pitch, double fallDistance,
                              boolean flying, boolean gliding, int ping) {
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgReport = settings.createGroup("Report");

    private final Setting<Integer> window = sgGeneral.add(new IntSetting.Builder()
        .name("window")
        .description("How many seconds of packets and player state to keep before a kick.")
        .defaultValue(2)
        .range(1, 10)
        .sliderRange(1, 10)
        .build()
    );

    private final Setting<Boolean> toast = sgGeneral.add(new BoolSetting.Builder()
        .name("notification")
        .description("Shows a notification when a report was saved.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> maxFileSize = sgGeneral.add(new IntSetting.Builder()
        .name("max-file-size")
        .description("Starts a new log once the file is larger than this many MB. The previous log is kept as kick-forensics.old.log. 0 to disable.")
        .defaultValue(10)
        .min(0)
        .sliderRange(0, 100)
        .build()
    );

    private final Setting<Boolean> receivedPackets = sgReport.add(new BoolSetting.Builder()
        .name("received-packets")
        .description("Includes packets that the server sent to you.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Set<PacketType<? extends @NonNull Packet<?>>>> ignoredPackets = sgReport.add(new PacketListSetting.Builder()
        .name("ignored-packets")
        .description("Packets that are left out of the report.")
        .build()
    );

    private final Setting<Boolean> activeModules = sgReport.add(new BoolSetting.Builder()
        .name("active-modules")
        .description("Lists the modules that were active when you got kicked.")
        .defaultValue(true)
        .build()
    );

    // Packets are recorded on the network thread.
    private final Object lock = new Object();
    private final Deque<PacketEntry> packets = new ArrayDeque<>();
    private final Deque<StateEntry> states = new ArrayDeque<>();
    private final Deque<Long> keepAliveSent = new ArrayDeque<>();
    private final Deque<Long> keepAliveReceived = new ArrayDeque<>();
    private final Deque<Long> transactionSent = new ArrayDeque<>();
    private final Deque<Long> transactionReceived = new ArrayDeque<>();

    public KickForensicsModule() {
        super(WurstMeteorAddon.CATEGORY, "kick-forensics", "Writes the last packets and your movement to a file when you get kicked, so that you can find out why.");
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WHorizontalList list = theme.horizontalList();
        WButton openLog = list.add(theme.button("Open Log")).widget();
        openLog.action = () -> {
            if (Files.exists(FILE)) Blaze3D.openPath(FILE);
            else info("There are no reports yet.");
        };
        WButton openFolder = list.add(theme.button("Open Folder")).widget();
        openFolder.action = () -> {
            try {
                Files.createDirectories(FILE.getParent());
                Blaze3D.openPath(FILE.getParent());
            } catch (IOException e) {
                WurstMeteorAddon.LOG.error("Could not create {}", FILE.getParent(), e);
            }
        };
        return list;
    }

    @Override
    public void onActivate() {
        clear();
    }

    @Override
    public void onDeactivate() {
        clear();
    }

    private void clear() {
        synchronized (lock) {
            packets.clear();
            states.clear();
            keepAliveSent.clear();
            keepAliveReceived.clear();
            transactionSent.clear();
            transactionReceived.clear();
        }
    }

    // Recording

    @EventHandler(priority = EventPriority.LOWEST)
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(mc.player.getUUID());
        StateEntry state = new StateEntry(System.currentTimeMillis(), mc.player.tickCount, mc.player.position(), mc.player.getDeltaMovement(), mc.player.onGround(),
            mc.player.getYRot(), mc.player.getXRot(), mc.player.fallDistance, mc.player.getAbilities().flying, mc.player.isFallFlying(), info == null ? -1 : info.getLatency());
        synchronized (lock) {
            states.addLast(state);
            prune(state.time());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    private void onPacketReceived(PacketEvent.Receive event) {
        if (isClient(event.connection)) record(event.packet, false);
    }

    @EventHandler
    private void onPacketSent(PacketEvent.Sent event) {
        if (isClient(event.connection)) record(event.packet, true);
    }

    /** In singleplayer, there are also events for the server's side of the connection. */
    private static boolean isClient(Connection connection) {
        return connection.getReceiving() == PacketFlow.CLIENTBOUND;
    }

    private void record(Packet<?> packet, boolean sent) {
        long now = System.currentTimeMillis();
        boolean keepAlive = packet instanceof ServerboundKeepAlivePacket || packet instanceof ClientboundKeepAlivePacket;
        boolean transaction = packet instanceof ServerboundPongPacket || packet instanceof ClientboundPingPacket;
        boolean ignored = ignoredPackets.get().contains(packet.type()) || !sent && !receivedPackets.get();

        PacketEntry entry = ignored ? null : createEntry(now, sent, packet);
        synchronized (lock) {
            if (keepAlive) (sent ? keepAliveSent : keepAliveReceived).addLast(now);
            if (transaction) (sent ? transactionSent : transactionReceived).addLast(now);
            if (entry != null) packets.addLast(entry);
            prune(now);
        }
    }

    private static PacketEntry createEntry(long time, boolean sent, Packet<?> packet) {
        String name = packet.type().id().getPath();
        String details = describe(packet);
        boolean movement = packet instanceof ServerboundMovePlayerPacket || packet instanceof ServerboundMoveVehiclePacket;
        // Sent packets are small, so they can be formatted later. Received ones can contain entire chunks.
        return new PacketEntry(time, sent, sent && details == null ? packet : null, name, details, movement, isFlightRelated(packet, name));
    }

    private static boolean isFlightRelated(Packet<?> packet, String name) {
        return packet instanceof ServerboundPlayerCommandPacket || name.contains("move") || name.contains("position") || name.contains("teleport")
            || name.contains("motion") || name.contains("abilities") || name.contains("vehicle") || name.contains("player_input") || name.contains("explode");
    }

    /** Returns null for packets that need no special treatment. */
    private static String describe(Packet<?> packet) {
        return switch (packet) {
            case ServerboundMovePlayerPacket move -> {
                StringBuilder text = new StringBuilder();
                if (move.hasPosition()) text.append("pos=(").append(format(move.getX(0))).append(", ").append(format(move.getY(0))).append(", ").append(format(move.getZ(0))).append(") ");
                if (move.hasRotation()) text.append("rot=(").append(format(move.getYRot(0))).append(", ").append(format(move.getXRot(0))).append(") ");
                yield text.append("onGround=").append(move.isOnGround()).append(" horizontalCollision=").append(move.horizontalCollision()).toString();
            }
            case ServerboundMoveVehiclePacket move -> move.movingTo() + " onGround=" + move.onGround();
            case ServerboundPlayerCommandPacket command -> command.getAction() + " data=" + command.getData();
            // Commands can contain passwords, and people share these logs.
            case ServerboundChatCommandPacket command -> commandName(command.command());
            case ServerboundChatCommandSignedPacket command -> commandName(command.command());
            case ServerboundPlayerActionPacket action -> action.getAction() + " pos=(" + action.getPos().toShortString() + ") " + action.getDirection();
            case ClientboundPlayerPositionPacket position -> "[correction] id=" + position.id() + " " + format(position.change()) + " relative=" + position.relatives();
            case ClientboundTeleportEntityPacket teleport when isSelf(teleport.id()) -> "[correction] " + format(teleport.change());
            case ClientboundEntityPositionSyncPacket sync when isSelf(sync.id()) -> "[correction] " + sync.position();
            case ClientboundMoveVehiclePacket move -> "[correction] " + move.movingTo();
            case ClientboundSetEntityMotionPacket motion when isSelf(motion.id()) -> "[velocity] " + format(motion.movement());
            case ClientboundDisconnectPacket disconnect -> "reason=" + disconnect.reason().getString();
            case ClientboundPlayerAbilitiesPacket abilities -> "flying=" + abilities.isFlying() + " canFly=" + abilities.canFly() + " flyingSpeed=" + format(abilities.getFlyingSpeed());
            default -> null;
        };
    }

    private static String commandName(String command) {
        int end = command.indexOf(' ');
        return "/" + (end == -1 ? command : command.substring(0, end) + " <arguments hidden>");
    }

    private static boolean isSelf(int entityId) {
        // Read on the network thread, so the player can disappear at any time.
        var player = MeteorClient.mc.player;
        return player != null && player.getId() == entityId;
    }

    private void prune(long now) {
        long windowMs = window.get() * 1000L;
        while (!packets.isEmpty() && now - packets.peekFirst().time() > windowMs) packets.removeFirst();
        while (!states.isEmpty() && now - states.peekFirst().time() > windowMs) states.removeFirst();
        for (Deque<Long> times : List.of(keepAliveSent, keepAliveReceived, transactionSent, transactionReceived)) {
            while (!times.isEmpty() && now - times.peekFirst() > CADENCE_WINDOW_MS) times.removeFirst();
        }
    }

    // Report

    /** Called when the server ends the connection, while the world is still loaded. */
    public void onDisconnected(Component reason) {
        if (!isActive()) return;

        String report;
        synchronized (lock) {
            report = createReport(reason, System.currentTimeMillis());
        }

        try {
            Files.createDirectories(FILE.getParent());
            if (maxFileSize.get() > 0 && Files.exists(FILE) && Files.size(FILE) > maxFileSize.get() * 1024L * 1024L) {
                Files.move(FILE, FILE.resolveSibling("kick-forensics.old.log"), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(FILE, report, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            WurstMeteorAddon.LOG.error("Could not write {}", FILE, e);
            return;
        }

        WurstMeteorAddon.LOG.info("Saved a kick report to {}", FILE);
        // The chat is gone at this point.
        if (toast.get()) mc.gui.toastManager().addToast(new MeteorToast.Builder(title).text("Saved the kick report.").icon(Items.WRITABLE_BOOK).build());
    }

    private String createReport(Component reason, long now) {
        List<String> lines = new ArrayList<>();
        lines.add("KickForensics @ " + TIME_FORMAT.format(Instant.ofEpochMilli(now)));
        lines.add("Phase: " + (mc.level != null ? "play" : mc.getConnection() != null ? "configuration" : "login"));
        lines.add("Server: " + (mc.level != null ? Utils.getWorldName() : "<unknown>"));
        lines.add("Brand: " + (mc.getConnection() != null ? mc.getConnection().serverBrand() : "<unknown>"));
        lines.add("TPS: " + format(TickRate.INSTANCE.getTickRate()) + ", last time update " + format(TickRate.INSTANCE.getTimeSinceLastTick()) + "s ago");
        lines.add("Window: " + window.get() + "s");
        lines.add("Reason: " + reason.getString());
        ComponentSerialization.CODEC.encodeStart(JsonOps.INSTANCE, reason).result().ifPresent(json -> lines.add("Reason JSON: " + new Gson().toJson(json)));
        if (activeModules.get()) lines.add("Active modules: " + Modules.get().getActive().stream().map(module -> module.name).sorted().collect(Collectors.joining(", ")));
        lines.add("KeepAlive cadence C2S: " + formatCadence(keepAliveSent, now));
        lines.add("KeepAlive cadence S2C: " + formatCadence(keepAliveReceived, now));
        lines.add("Transaction cadence C2S: " + formatCadence(transactionSent, now));
        lines.add("Transaction cadence S2C: " + formatCadence(transactionReceived, now));

        lines.add("");
        lines.add("-- Player state --");
        if (states.isEmpty()) lines.add("<no player state recorded>");
        for (StateEntry state : states) lines.add(format(state, now));

        addPackets(lines, "Packets", now, entry -> true);
        addPackets(lines, "Flight-related packets", now, PacketEntry::flight);
        addPackets(lines, "Movement packets sent", now, PacketEntry::movement);
        lines.add("----");
        lines.add("");
        return String.join(System.lineSeparator(), lines);
    }

    private void addPackets(List<String> lines, String title, long now, Predicate<PacketEntry> filter) {
        lines.add("");
        lines.add("-- " + title + " --");
        int size = lines.size();
        for (PacketEntry entry : packets) {
            if (filter.test(entry)) lines.add(format(entry, now));
        }
        if (lines.size() == size) lines.add("<none>");
    }

    private static String format(PacketEntry entry, long now) {
        String details = entry.details();
        if (details == null && entry.packet() instanceof Record packet) {
            details = packet.toString();
            if (details.length() > MAX_DETAIL_LENGTH) details = details.substring(0, MAX_DETAIL_LENGTH) + "...";
        }
        return String.format(Locale.ROOT, "%+dms %s %s%s", entry.time() - now, entry.sent() ? "C2S" : "S2C", entry.name(), details == null ? "" : " " + details);
    }

    private static String format(StateEntry state, long now) {
        return String.format(Locale.ROOT, "%+dms tick=%d pos=%s vel=%s onGround=%s yaw=%s pitch=%s fall=%.2f flying=%s gliding=%s ping=%d", state.time() - now, state.tick(),
            format(state.pos()), format(state.velocity()), state.onGround(), format(state.yaw()), format(state.pitch()), state.fallDistance(), state.flying(), state.gliding(), state.ping());
    }

    private static String format(PositionMoveRotation change) {
        return "pos=" + format(change.position()) + " vel=" + format(change.deltaMovement()) + " rot=(" + format(change.yRot()) + ", " + format(change.xRot()) + ")";
    }

    private static String format(Vec3 vec) {
        return "(" + format(vec.x) + ", " + format(vec.y) + ", " + format(vec.z) + ")";
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static String formatCadence(Deque<Long> times, long now) {
        if (times.size() < 2) return "<insufficient data>";

        Long[] array = times.toArray(Long[]::new);
        int last = array.length - 1;
        return (array[last] - array[0]) / last + "ms avg, " + (array[last] - array[last - 1]) + "ms last, " + (now - array[last]) + "ms ago";
    }
}
