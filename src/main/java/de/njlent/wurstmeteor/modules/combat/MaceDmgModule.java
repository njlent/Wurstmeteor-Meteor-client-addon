package de.njlent.wurstmeteor.modules.combat;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import de.njlent.wurstmeteor.util.PositionPackets;
import meteordevelopment.meteorclient.events.entity.player.AttackEntityEvent;
import meteordevelopment.meteorclient.events.entity.player.SendMovementPacketsEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public class MaceDmgModule extends Module {
    // Maces only smash above this fall distance.
    private static final double MIN_HEIGHT = 1.5;
    private static final double MAX_HEIGHT = 50.0;
    // ServerGamePacketListenerImpl.handleMovePlayer() allows sqrt(100 * packets) blocks per tick for up to 5 movement
    // packets. After that, every further packet only gets 10 blocks.
    private static final int VANILLA_MAX_PACKETS = 5;
    // Paper allows 10 * packets blocks for up to 20 movement packets, but only after a packet without any movement.
    private static final int PAPER_MAX_PACKETS = 20;
    private static final double SAFETY_MARGIN = 0.05;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<ServerType> serverType = sgGeneral.add(new EnumSetting.Builder<ServerType>()
        .name("server-type")
        .description("Vanilla and Fabric servers accept up to 22.3 blocks, Paper servers up to 50.")
        .defaultValue(ServerType.Vanilla)
        .build()
    );

    private final Setting<Double> height = sgGeneral.add(new DoubleSetting.Builder()
        .name("height")
        .description("Highest fall to fake. Limited by the server type and the free space above you.")
        .defaultValue(22.3)
        .range(1.6, MAX_HEIGHT)
        .sliderRange(1.6, MAX_HEIGHT)
        .build()
    );

    private final Setting<Integer> auraBurstTargets = sgGeneral.add(new IntSetting.Builder()
        .name("aura-burst-targets")
        .description("How many targets multi-aura smashes at once. On vanilla servers, only the first one gets the full height and the others get about 10 blocks.")
        .defaultValue(3)
        .range(1, 5)
        .sliderRange(1, 5)
        .build()
    );

    private final Setting<Boolean> ignoreCreative = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-creative")
        .description("Does not spoof movement when hitting creative mode players, since they take no damage.")
        .defaultValue(true)
        .build()
    );

    private int movePacketsThisTick;
    private int movePacketsLastTick;
    private Vec3 positionLastTick;
    private Vec3 positionThisTick;
    private boolean smashedThisTick;
    private boolean fallResetPending;

    public MaceDmgModule() {
        super(WurstMeteorAddon.CATEGORY, "mace-dmg", "Spoofs vertical movement packets before mace hits for higher smash damage.");
    }

    @Override
    public void onActivate() {
        // The player's own movement packet may already have been sent.
        movePacketsThisTick = 1;
        movePacketsLastTick = 0;
        positionLastTick = null;
        positionThisTick = null;
        smashedThisTick = false;
        fallResetPending = false;
    }

    @Override
    public void onDeactivate() {
        afterAttack();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        movePacketsLastTick = movePacketsThisTick;
        movePacketsThisTick = 0;
        positionLastTick = positionThisTick;
        positionThisTick = mc.player == null ? null : mc.player.position();
        smashedThisTick = false;
    }

    @EventHandler
    private void onPacketSent(PacketEvent.Sent event) {
        if (event.packet instanceof ServerboundMovePlayerPacket) movePacketsThisTick++;
    }

    @EventHandler
    private void onAttackEntity(AttackEntityEvent event) {
        if (mc.player == null || mc.level == null || mc.getConnection() == null) return;
        if (!isHoldingMace() || mc.player.isFallFlying()) return;
        if (!isValidTarget(event.entity)) return;

        int fillers = fillersNeeded();
        double fakeHeight = findFreeHeight(Math.min(height.get(), allowedHeight(fillers)));
        if (fakeHeight <= MIN_HEIGHT) return;

        // A real fall that is already higher would only be weakened by the spoofed one. The first hit uses it up.
        boolean realFall = !smashedThisTick && MaceItem.canSmashAttack(mc.player) && mc.player.fallDistance > fakeHeight;
        smashedThisTick = true;
        if (realFall) return;

        for (int i = 0; i < fillers; i++) PositionPackets.sendOffset(0.0);
        PositionPackets.sendOffset(fakeHeight);
        PositionPackets.sendOffset(0.0);
        fallResetPending = true;
    }

    // If the hit was blocked or cancelled, the fake fall would otherwise hurt us on the next packet on the ground.
    @EventHandler
    private void onSendMovementPackets(SendMovementPacketsEvent.Pre event) {
        afterAttack();
    }

    /** Called right after the attack packet was sent. */
    public void afterAttack() {
        if (!fallResetPending) return;
        fallResetPending = false;
        PositionPackets.resetFallDistance();
    }

    public boolean isHoldingMace() {
        return mc.player != null && mc.player.getMainHandItem().is(Items.MACE);
    }

    public int getAuraBurstTargets() {
        return auraBurstTargets.get();
    }

    private boolean isValidTarget(Entity entity) {
        if (entity == null || !entity.isAlive()) return false;
        if (ignoreCreative.get() && entity instanceof Player player && player.isCreative()) return false;
        return entity instanceof LivingEntity || entity instanceof EnderDragonPart;
    }

    // Packets without movement raise the distance that the server allows for the next one. The server may handle the last
    // client tick together with this one, so its packets could count too.
    private int fillersNeeded() {
        int fillers = Math.max(0, VANILLA_MAX_PACKETS - 1 - movePacketsLastTick - movePacketsThisTick);
        return serverType.get() == ServerType.Paper ? Math.max(1, fillers) : fillers;
    }

    private double allowedHeight(int fillers) {
        int minPackets = movePacketsThisTick + fillers + 1;
        int maxPackets = minPackets + movePacketsLastTick;
        double distance = allowedDistance(minPackets, maxPackets) - SAFETY_MARGIN;

        // The distance is measured from where the server tick started, which is up to one client tick behind us.
        Vec3 moved = positionLastTick == null ? Vec3.ZERO : mc.player.position().subtract(positionLastTick);
        double heightSqr = distance * distance - moved.horizontalDistanceSqr();
        return heightSqr <= 0.0 ? 0.0 : Math.sqrt(heightSqr) - Math.max(0.0, moved.y);
    }

    private double allowedDistance(int minPackets, int maxPackets) {
        if (serverType.get() == ServerType.Paper) return maxPackets <= PAPER_MAX_PACKETS ? 10.0 * minPackets : 10.0;
        return maxPackets <= VANILLA_MAX_PACKETS ? 10.0 * Math.sqrt(minPackets) : 10.0;
    }

    // The server rejects moves into blocks, so look for the highest free spot above the player.
    private double findFreeHeight(double maxHeight) {
        AABB playerBox = mc.player.getBoundingBox();
        if (!isFree(playerBox)) return 0.0;

        for (double distance = maxHeight; distance > MIN_HEIGHT; distance -= 0.25) {
            AABB box = playerBox.move(0.0, distance, 0.0);
            if (isLoaded(box) && isFree(box)) return distance;
        }

        return 0.0;
    }

    private boolean isLoaded(AABB box) {
        return BlockPos.betweenClosedStream(box.deflate(1.0E-7))
            .allMatch(pos -> mc.level.isOutsideBuildHeight(pos) || mc.level.isLoaded(pos));
    }

    private boolean isFree(AABB box) {
        return mc.level.noBlockCollision(mc.player, box) && mc.level.noEntityCollision(mc.player, box);
    }

    public enum ServerType {
        Vanilla,
        Paper
    }
}
