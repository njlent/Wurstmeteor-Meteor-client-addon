package de.njlent.wurstmeteor.modules.render;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import de.njlent.wurstmeteor.util.PearlOwners;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

public class PearlEspModule extends Module {
    // Pearls in a stasis chamber bob slightly above the bubble column.
    private static final int STASIS_BLOCKS_BELOW = 2;
    private static final int STASIS_MIN_AGE = 40;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgOwners = settings.createGroup("Owners");

    private final Setting<SettingColor> color = sgGeneral.add(new ColorSetting.Builder()
        .name("color")
        .description("Color for pearl ESP.")
        .defaultValue(new SettingColor(255, 0, 255, 120))
        .build()
    );

    private final Setting<SettingColor> stasisColor = sgGeneral.add(new ColorSetting.Builder()
        .name("stasis-color")
        .description("Color for pearls waiting in a stasis chamber.")
        .defaultValue(new SettingColor(0, 200, 255, 120))
        .build()
    );

    private final Setting<Boolean> highlightHeld = sgGeneral.add(new BoolSetting.Builder()
        .name("highlight-held")
        .description("Highlights players holding ender pearls.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> trajectory = sgGeneral.add(new BoolSetting.Builder()
        .name("trajectory")
        .description("Draws a simple predicted pearl trajectory.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> tracers = sgGeneral.add(new BoolSetting.Builder()
        .name("tracers")
        .description("Draws tracers to pearls and holders.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> chatAlerts = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-alerts")
        .description("Prints a warning when a new pearl appears.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> showOwners = sgOwners.add(new BoolSetting.Builder()
        .name("show-owners")
        .description("Shows who threw a pearl above it.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> labelScale = sgOwners.add(new DoubleSetting.Builder()
        .name("label-scale")
        .description("Size of the owner label.")
        .defaultValue(1.0)
        .min(0.1)
        .sliderRange(0.5, 2.0)
        .visible(showOwners::get)
        .build()
    );

    private final Setting<Boolean> inferOwners = sgOwners.add(new BoolSetting.Builder()
        .name("infer-owners")
        .description("Guesses the owner of a pearl that appears or disappears in the same moment as a player joins or leaves.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> rememberOwners = sgOwners.add(new BoolSetting.Builder()
        .name("remember-owners")
        .description("Saves the owners of pearls in stasis chambers, so that you still see them after rejoining.")
        .defaultValue(true)
        .build()
    );

    private final Set<UUID> alertedPearls = new HashSet<>();
    private final PearlOwners owners = new PearlOwners();

    public PearlEspModule() {
        super(WurstMeteorAddon.CATEGORY, "pearl-esp", "Highlights thrown ender pearls and players holding pearls.");
    }

    @Override
    public void onActivate() {
        owners.start();
    }

    @Override
    public void onDeactivate() {
        alertedPearls.clear();
        owners.clear();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        owners.clear();
    }

    @EventHandler
    private void onPacketReceived(PacketEvent.Receive event) {
        owners.onPacket(event.packet);
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;
        owners.tick();

        Set<UUID> seen = new HashSet<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity.getType() != EntityTypes.ENDER_PEARL) continue;

            owners.resolve(entity);
            PearlOwners.Owner owner = owners.get(entity, inferOwners.get());
            if (rememberOwners.get() && owner != null && isInStasis(entity)) owners.save(entity.getUUID(), owner);

            seen.add(entity.getUUID());
            if (alertedPearls.add(entity.getUUID()) && chatAlerts.get()) {
                info("Ender pearl from %s detected at %s, %s, %s.", describe(owner), entity.getBlockX(), entity.getBlockY(), entity.getBlockZ());
            }
        }
        alertedPearls.retainAll(seen);
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;

        Color side = new Color(color.get());
        Color line = new Color(color.get()).a(220);
        Color stasisSide = new Color(stasisColor.get());
        Color stasisLine = new Color(stasisColor.get()).a(220);

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity.getType() == EntityTypes.ENDER_PEARL) {
                boolean stasis = isInStasis(entity);
                Color pearlLine = stasis ? stasisLine : line;
                AABB box = entity.getBoundingBox().inflate(0.15);
                event.renderer.box(box, stasis ? stasisSide : side, pearlLine, ShapeMode.Both, 0);
                if (tracers.get() && RenderUtils.center != null) event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z, box.getCenter().x, box.getCenter().y, box.getCenter().z, pearlLine);
                if (trajectory.get() && !stasis) renderTrajectory(event, entity, line);
                continue;
            }

            if (highlightHeld.get() && entity instanceof Player player && player != mc.player && isHoldingPearl(player)) {
                AABB box = player.getBoundingBox().inflate(0.08);
                event.renderer.box(box, side, line, ShapeMode.Lines, 0);
                if (tracers.get() && RenderUtils.center != null) event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z, box.getCenter().x, box.getCenter().y, box.getCenter().z, line);
            }
        }
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (!showOwners.get() || mc.player == null || mc.level == null) return;

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity.getType() != EntityTypes.ENDER_PEARL) continue;

            Vector3d pos = new Vector3d(
                Mth.lerp(event.tickDelta, entity.xOld, entity.getX()),
                Mth.lerp(event.tickDelta, entity.yOld, entity.getY()) + 0.75,
                Mth.lerp(event.tickDelta, entity.zOld, entity.getZ())
            );
            if (!NametagUtils.to2D(pos, labelScale.get())) continue;

            boolean stasis = isInStasis(entity);
            String text = describe(owners.get(entity, inferOwners.get())) + (stasis ? " [stasis]" : "");
            Color textColor = new Color(stasis ? stasisColor.get() : color.get()).a(255);

            NametagUtils.begin(pos, event.graphics);
            TextRenderer renderer = TextRenderer.get();
            renderer.begin(event.graphics, 1.0, false, true);
            renderer.render(text, -renderer.getWidth(text) / 2.0, -renderer.getHeight(), textColor, true);
            renderer.end();
            NametagUtils.end(event.graphics);
        }
    }

    private String describe(PearlOwners.Owner owner) {
        if (owner == null) return "unknown player";
        if (owner.uuid().equals(mc.player.getUUID())) return "you";
        return owner.inferred() ? owner.name() + " (inferred)" : owner.name();
    }

    private boolean isInStasis(Entity pearl) {
        if (pearl.tickCount < STASIS_MIN_AGE) return false;

        BlockPos.MutableBlockPos pos = pearl.blockPosition().mutable();
        for (int i = 0; i <= STASIS_BLOCKS_BELOW; i++) {
            BlockState state = mc.level.getBlockState(pos);
            if (state.is(Blocks.BUBBLE_COLUMN)) return !state.getValue(BubbleColumnBlock.DRAG_DOWN);
            if (!state.isAir() && state.getFluidState().isEmpty() && !state.getCollisionShape(mc.level, pos).isEmpty()) return false;
            pos.move(0, -1, 0);
        }
        return false;
    }

    private void renderTrajectory(Render3DEvent event, Entity pearl, Color line) {
        Vec3 pos = pearl.position();
        Vec3 velocity = pearl.getDeltaMovement();

        for (int i = 0; i < 80; i++) {
            Vec3 next = pos.add(velocity);
            HitResult hit = mc.level.clip(new ClipContext(pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pearl));
            Vec3 end = hit.getType() == HitResult.Type.MISS ? next : hit.getLocation();
            event.renderer.line(pos.x, pos.y, pos.z, end.x, end.y, end.z, line);
            if (hit.getType() != HitResult.Type.MISS) {
                event.renderer.box(new AABB(end.subtract(0.25, 0.25, 0.25), end.add(0.25, 0.25, 0.25)), new Color(line).a(45), line, ShapeMode.Both, 0);
                return;
            }

            pos = next;
            velocity = velocity.scale(pearl.isInWater() ? 0.8 : 0.99);
            if (!pearl.isNoGravity()) velocity = velocity.add(0, -0.03, 0);
            if (pos.y < mc.level.getMinY() - 4 || velocity.lengthSqr() < 1.0E-4) return;
        }
    }

    private boolean isHoldingPearl(Player player) {
        return player.getMainHandItem().is(Items.ENDER_PEARL) || player.getOffhandItem().is(Items.ENDER_PEARL);
    }
}
