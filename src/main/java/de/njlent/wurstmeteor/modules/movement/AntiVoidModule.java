package de.njlent.wurstmeteor.modules.movement;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import de.njlent.wurstmeteor.util.PositionPackets;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.player.SendMovementPacketsEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.CollisionShapeEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.movement.Flight;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidIds;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

public class AntiVoidModule extends Module {
    // Servers send the player back when they move more than 10 blocks in one packet.
    private static final double MAX_CLIMB_PER_TICK = 9.0;
    // Servers kick players who float for 80 ticks without moving down by more than 0.03125 blocks.
    private static final int ANTI_KICK_INTERVAL = 30;
    private static final int ANTI_KICK_TICKS = 3;
    private static final double ANTI_KICK_STEP = 0.035;
    // After 22 ticks, the fall that the server simulates would reach lava one block below us.
    private static final int LAVA_RESET_INTERVAL = 15;
    // Falling players move up to 4 blocks per tick.
    private static final int LAVA_SCAN_DEPTH = 8;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgLava = settings.createGroup("Lava");

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("How to save you. FalseFloor makes the void and lava solid, the others react once you are falling.")
        .defaultValue(Mode.FalseFloor)
        .onChanged(value -> reset())
        .build()
    );

    private final Setting<Integer> floorDepth = sgGeneral.add(new IntSetting.Builder()
        .name("floor-depth")
        .description("How many blocks below the bottom of the world the false floor is. The void deals damage from 64 blocks.")
        .defaultValue(4)
        .range(1, 60)
        .sliderRange(1, 60)
        .visible(() -> mode.get() == Mode.FalseFloor)
        .build()
    );

    private final Setting<Boolean> gateAtVoidLevel = sgGeneral.add(new BoolSetting.Builder()
        .name("respond-only-at-void-level")
        .description("Only triggers shortly before the void deals damage, or just above lava.")
        .defaultValue(false)
        .visible(() -> mode.get() != Mode.FalseFloor)
        .build()
    );

    private final Setting<Boolean> antiKick = sgGeneral.add(new BoolSetting.Builder()
        .name("anti-kick")
        .description("Moves down a tiny bit from time to time, so that servers don't kick you for flying.")
        .defaultValue(true)
        .visible(() -> mode.get() == Mode.FalseFloor || mode.get() == Mode.AirWalk)
        .build()
    );

    private final Setting<Boolean> rescueOnVoidDamage = sgGeneral.add(new BoolSetting.Builder()
        .name("rescue-on-void-damage")
        .description("When the void damages you, enables this module even if it is turned off and moves you back up onto a false floor.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("notify")
        .description("Warns when AntiVoid rescues you.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> detectLava = sgLava.add(new BoolSetting.Builder()
        .name("detect-lava")
        .description("Also protects you from lava below you.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> lavaClearance = sgLava.add(new IntSetting.Builder()
        .name("lava-clearance")
        .description("How many blocks above the lava the false floor is. Lowered automatically where the ceiling is too low to walk.")
        .defaultValue(1)
        .range(1, 4)
        .sliderRange(1, 4)
        .visible(() -> detectLava.get() && mode.get() == Mode.FalseFloor)
        .build()
    );

    private final Setting<Integer> lavaBuffer = sgLava.add(new IntSetting.Builder()
        .name("lava-buffer")
        .description("Blocks above lava to trigger rescue.")
        .defaultValue(2)
        .range(0, 12)
        .sliderRange(0, 12)
        .visible(() -> detectLava.get() && mode.get() != Mode.FalseFloor)
        .build()
    );

    private Vec3 lastSafePos;
    private boolean airWalkActive;
    private double airWalkY;
    private boolean jumpWasDown;
    private boolean notifiedThisFall;
    private boolean rescuedFromVoid;
    private double lastFallDistance;
    private int floatingTicks;
    private int lavaResetTimer;
    private Vec3 positionBeforeDip;
    private boolean onGroundBeforeDip;

    public AntiVoidModule() {
        super(WurstMeteorAddon.CATEGORY, "anti-void", "Prevents falling into the void or lava.");
        MeteorClient.EVENT_BUS.subscribe(new VoidDamageListener());
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    private void reset() {
        lastSafePos = null;
        airWalkActive = false;
        airWalkY = Double.NaN;
        jumpWasDown = false;
        notifiedThisFall = false;
        rescuedFromVoid = false;
        lastFallDistance = 0.0;
        floatingTicks = 0;
        lavaResetTimer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.player.connection == null) return;
        lastFallDistance = mc.player.fallDistance;

        if (airWalkActive && isBackOnSurface()) {
            airWalkActive = false;
            airWalkY = Double.NaN;
            jumpWasDown = false;
            notifiedThisFall = false;
        }

        // The player can still count as on the ground while already being past the edge.
        if (mc.player.onGround() && isSupported() && !mc.player.isInWater() && !mc.player.isInLava() && !isOnFalseFloor()) {
            lastSafePos = mc.player.position();
            notifiedThisFall = false;
            rescuedFromVoid = false;
        }
        if (mc.player.isFallFlying() || mc.player.isSpectator() || mc.player.isPassenger()) return;

        if (hasVoidFloor()) {
            climbToVoidFloor();
            return;
        }

        if (airWalkActive) {
            applyAirWalk();
            return;
        }

        if (mc.player.getDeltaMovement().y >= 0 || mc.player.fallDistance <= 2F) return;
        if (!isOverVoid() && !isOverLava()) return;

        switch (mode.get()) {
            case Flight -> {
                Flight flight = Modules.get().get(Flight.class);
                if (flight != null && !flight.isActive()) flight.toggle();
                notifySave("enabled Flight");
            }
            case AirWalk -> {
                airWalkActive = true;
                airWalkY = mc.player.getY();
                PositionPackets.resetFallDistance();
                applyAirWalk();
                notifySave("started AirWalk");
            }
            case Rubberband -> {
                if (lastSafePos == null) return;

                mc.player.setDeltaMovement(0, 0, 0);
                mc.player.fallDistance = 0;
                mc.player.setPos(lastSafePos.x, lastSafePos.y, lastSafePos.z);
                // Moving up in the air makes the server forget the fall, but landing right away would hurt.
                PositionPackets.sendOffset(0.0);
                mc.player.setOnGround(true);
                notifySave("returned to the last safe position");
            }
        }
    }

    @EventHandler
    private void onSendMovementPackets(SendMovementPacketsEvent.Pre event) {
        if (mc.player == null || mc.level == null || mc.player.isPassenger()) return;

        boolean onFalseFloor = isOnFalseFloor();
        // There is no floor on the server, but it would still deal fall damage for landing.
        boolean landed = onFalseFloor && lastFallDistance > 1.0;
        if (landed && mc.player.getY() < mc.level.getMinY()) notifySave("caught you with a false floor");

        boolean aboveLava = (mode.get() == Mode.FalseFloor && detectLava.get() || airWalkActive) && isAboveLava();
        lavaResetTimer = aboveLava ? lavaResetTimer - 1 : 0;

        if (landed || aboveLava && lavaResetTimer <= 0) {
            PositionPackets.resetFall();
            lavaResetTimer = LAVA_RESET_INTERVAL;
        }

        if (!antiKick.get() || !(onFalseFloor || airWalkActive) || !isFloating()) {
            floatingTicks = 0;
            return;
        }

        int dip = ++floatingTicks - ANTI_KICK_INTERVAL;
        if (dip <= 0) return;
        if (dip == ANTI_KICK_TICKS) floatingTicks = 0;

        // Move down in several ticks, because the server may handle two client ticks at once.
        positionBeforeDip = mc.player.position();
        onGroundBeforeDip = mc.player.onGround();
        mc.player.setPos(positionBeforeDip.subtract(0.0, dip * ANTI_KICK_STEP, 0.0));
        mc.player.setOnGround(false);
    }

    @EventHandler
    private void onSentMovementPackets(SendMovementPacketsEvent.Post event) {
        if (positionBeforeDip == null) return;

        mc.player.setPos(positionBeforeDip);
        mc.player.setOnGround(onGroundBeforeDip);
        positionBeforeDip = null;
    }

    @EventHandler
    private void onCollisionShape(CollisionShapeEvent event) {
        if (mc.player == null || mc.level == null || mc.player.isFallFlying()) return;
        if (isFalseFloor(event.pos, event.state)) event.shape = Shapes.block();
    }

    private void notifySave(String action) {
        if (!notify.get() || notifiedThisFall) return;
        warning("AntiVoid triggered: %s.", action);
        notifiedThisFall = true;
    }

    private boolean hasVoidFloor() {
        return mode.get() == Mode.FalseFloor || rescuedFromVoid;
    }

    private int voidFloorY() {
        return mc.level.getMinY() - floorDepth.get();
    }

    private void climbToVoidFloor() {
        double surface = voidFloorY() + 1.0;
        double missing = surface - mc.player.getY();
        if (missing <= 0.0) return;

        mc.player.setDeltaMovement(0, 0, 0);
        mc.player.fallDistance = 0;
        mc.player.setPos(mc.player.getX(), mc.player.getY() + Math.min(missing, MAX_CLIMB_PER_TICK), mc.player.getZ());
        notifySave("moved you up to a false floor");
    }

    private boolean isFalseFloor(BlockPos pos, BlockState state) {
        if (hasVoidFloor() && state.isAir() && pos.getY() == voidFloorY()) return true;
        return mode.get() == Mode.FalseFloor && detectLava.get() && isLavaFloor(pos, state);
    }

    // Only lava below the player is solid. Otherwise, lava next to or above the player would become a wall or a ceiling.
    private boolean isLavaFloor(BlockPos pos, BlockState state) {
        int playerY = mc.player.getBlockY();
        if (state.getFluidState().is(FluidIds.LAVA)) return pos.getY() < playerY;
        if (pos.getY() > playerY || !state.isAir()) return false;

        BlockPos.MutableBlockPos below = pos.mutable();
        for (int distance = 1; distance <= lavaClearance.get(); distance++) {
            BlockState stateBelow = mc.level.getBlockState(below.setY(pos.getY() - distance));
            if (stateBelow.isAir()) continue;
            return stateBelow.getFluidState().is(FluidIds.LAVA) && distance <= clearanceAbove(below);
        }
        return false;
    }

    // Leaves two blocks to walk below low ceilings.
    private int clearanceAbove(BlockPos lavaPos) {
        BlockPos.MutableBlockPos above = lavaPos.mutable();
        int air = 0;
        while (air < lavaClearance.get() + 2 && mc.level.getBlockState(above.setY(lavaPos.getY() + air + 1)).isAir()) air++;
        return air - 2;
    }

    private boolean isAboveLava() {
        AABB box = mc.player.getBoundingBox();
        for (double x : new double[]{box.minX, box.maxX}) {
            for (double z : new double[]{box.minZ, box.maxZ}) {
                BlockPos.MutableBlockPos pos = BlockPos.containing(x, box.minY, z).mutable();
                for (int i = 0; i <= LAVA_SCAN_DEPTH; i++) {
                    BlockState state = mc.level.getBlockState(pos);
                    if (state.getFluidState().is(FluidIds.LAVA)) return true;
                    if (!state.isAir()) break;
                    pos.move(0, -1, 0);
                }
            }
        }
        return false;
    }

    private boolean isOnFalseFloor() {
        if (!mc.player.onGround()) return false;

        AABB box = mc.player.getBoundingBox();
        AABB feet = new AABB(box.minX, box.minY - 0.01, box.minZ, box.maxX, box.minY, box.maxZ).deflate(1.0E-7, 0.0, 1.0E-7);
        return BlockPos.betweenClosedStream(feet).anyMatch(pos -> pos.getY() < box.minY && isFalseFloor(pos, mc.level.getBlockState(pos)));
    }

    // Same check as in ServerGamePacketListenerImpl.noBlocksAround().
    private boolean isFloating() {
        AABB box = mc.player.getBoundingBox().inflate(0.0625).expandTowards(0.0, -0.55, 0.0);
        return BlockPos.betweenClosedStream(box).allMatch(pos -> mc.level.getBlockState(pos).isAir());
    }

    private void applyAirWalk() {
        if (Double.isNaN(airWalkY)) airWalkY = mc.player.getY();

        boolean jumpDown = mc.options.keyJump.isDown();
        if (jumpDown && !jumpWasDown) {
            double targetY = airWalkY + 1.0;
            AABB box = mc.player.getBoundingBox().move(0, targetY - mc.player.getY(), 0);
            if (mc.level.noCollision(mc.player, box)) airWalkY = targetY;
        }
        jumpWasDown = jumpDown;

        Vec3 velocity = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(velocity.x, 0, velocity.z);
        mc.player.setOnGround(true);
        mc.player.fallDistance = 0;
        if (Math.abs(mc.player.getY() - airWalkY) > 1.0E-4) mc.player.setPos(mc.player.getX(), airWalkY, mc.player.getZ());
    }

    private boolean isBackOnSurface() {
        return mc.player.onGround() || isSupported();
    }

    private boolean isSupported() {
        return !mc.level.noCollision(mc.player, mc.player.getBoundingBox().move(0, -0.05, 0));
    }

    private boolean isOverVoid() {
        double voidY = fixedVoidLevel();
        if (gateAtVoidLevel.get() && mc.player.getY() > voidY) return false;
        if (mc.player.getY() <= voidY && !mc.player.isInWater() && !mc.player.isInLava()) return true;

        int startY = mc.player.getBlockY();
        int minY = mc.level.getMinY();
        int endY = Math.max(minY, Mth.floor(voidY));
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        for (int y = startY; y >= endY; y--) {
            pos.set(mc.player.getBlockX(), y, mc.player.getBlockZ());
            BlockState state = mc.level.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) return false;
            if (!state.isAir()) return false;
        }

        return true;
    }

    private boolean isOverLava() {
        if (!detectLava.get()) return false;
        Integer lavaY = lavaYBelow();
        return lavaY != null && mc.player.getY() <= lavaY + lavaBuffer.get();
    }

    private Integer lavaYBelow() {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = mc.player.getBlockY(); y >= mc.level.getMinY(); y--) {
            pos.set(mc.player.getBlockX(), y, mc.player.getBlockZ());
            BlockState state = mc.level.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) return state.getFluidState().is(FluidIds.LAVA) ? y : null;
            if (!state.isAir()) return null;
        }
        return null;
    }

    // The void deals damage 64 blocks below the world.
    private double fixedVoidLevel() {
        return mc.level.getMinY() - 56.0;
    }

    public enum Mode {
        FalseFloor,
        Rubberband,
        AirWalk,
        Flight
    }

    // Modules only receive events while they are active, but this has to work while AntiVoid is turned off.
    private class VoidDamageListener {
        @EventHandler
        private void onPacketReceived(PacketEvent.Receive event) {
            if (!rescueOnVoidDamage.get() || !(event.packet instanceof ClientboundDamageEventPacket packet)) return;
            if (!packet.sourceType().is(DamageTypes.FELL_OUT_OF_WORLD)) return;

            mc.execute(() -> {
                if (mc.player == null || packet.entityId() != mc.player.getId() || !mc.player.isAlive()) return;
                if (!isActive()) toggle();
                rescuedFromVoid = true;
            });
        }
    }
}
