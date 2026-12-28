package de.njlent.wurstmeteor.modules.render;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import de.njlent.wurstmeteor.util.WorldRender;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.Dir;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Highlights blocks (and items) that shouldn't naturally be where they are, in all chunks around the player. */
public abstract class ChunkScanEspModule extends Module {
    private static final int MAX_NAMES_IN_ALERT = 4;

    public enum Style {
        Boxes,
        Tracers,
        Both;

        private boolean boxes() {
            return this != Tracers;
        }

        private boolean tracers() {
            return this != Boxes;
        }
    }

    private record BlockTarget(BlockPos pos, Block block, int excludeDir) {
    }

    protected final SettingGroup sgGeneral = settings.getDefaultGroup();
    protected final SettingGroup sgRender = settings.createGroup("Render");
    protected final SettingGroup sgAlerts = settings.createGroup("Alerts");

    private final Setting<Integer> area = sgGeneral.add(new IntSetting.Builder()
        .name("area")
        .description("How many chunks around you to scan in each direction. 5 scans 11x11 chunks.")
        .defaultValue(5)
        .range(0, 32)
        .sliderRange(0, 32)
        .onChanged(value -> scanTimer = 0)
        .build()
    );

    private final Setting<Boolean> stickyArea = sgGeneral.add(new BoolSetting.Builder()
        .name("sticky-area")
        .description("Keeps the scanned area in place until you leave it, so that you can find your way back to the results.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> blockScanInterval = sgGeneral.add(new IntSetting.Builder()
        .name("block-scan-interval")
        .description("How often blocks are scanned, in ticks. Higher values reduce lag.")
        .defaultValue(10)
        .range(1, 60)
        .sliderRange(1, 60)
        .build()
    );

    private final Setting<Integer> blockRenderLimit = sgGeneral.add(new IntSetting.Builder()
        .name("block-render-limit")
        .description("Maximum number of blocks to highlight, nearest chunks first. 0 for unlimited.")
        .defaultValue(500)
        .min(0)
        .sliderRange(0, 5000)
        .onChanged(value -> scanTimer = 0)
        .build()
    );

    private final Setting<Style> style = sgRender.add(new EnumSetting.Builder<Style>()
        .name("style")
        .description("What to draw.")
        .defaultValue(Style.Boxes)
        .build()
    );

    private final Setting<SettingColor> color = sgRender.add(new ColorSetting.Builder()
        .name("color")
        .description("Color of outlines and tracers.")
        .defaultValue(new SettingColor(255, 80, 80, 128))
        .build()
    );

    private final Setting<Boolean> fillBoxes = sgRender.add(new BoolSetting.Builder()
        .name("fill-boxes")
        .description("Draws filled boxes in addition to outlines.")
        .defaultValue(true)
        .visible(() -> style.get().boxes())
        .build()
    );

    private final Setting<Integer> fillOpacity = sgRender.add(new IntSetting.Builder()
        .name("fill-opacity")
        .description("Opacity of the filled boxes.")
        .defaultValue(64)
        .range(0, 255)
        .sliderRange(0, 255)
        .visible(() -> style.get().boxes() && fillBoxes.get())
        .build()
    );

    private final Setting<Boolean> tracerFlash = sgRender.add(new BoolSetting.Builder()
        .name("tracer-flash")
        .description("Lets tracers fade in and out.")
        .defaultValue(false)
        .visible(() -> style.get().tracers())
        .build()
    );

    private final Setting<Boolean> showCount = sgRender.add(new BoolSetting.Builder()
        .name("show-count")
        .description("Shows the number of results next to the module name in the active modules list.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> chatAlerts = sgAlerts.add(new BoolSetting.Builder()
        .name("chat-alerts")
        .description("Sends a chat message when the number of results changes.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> soundAlerts = sgAlerts.add(new BoolSetting.Builder()
        .name("sound-alerts")
        .description("Plays a sound when the number of results changes.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> alertCooldown = sgAlerts.add(new IntSetting.Builder()
        .name("alert-cooldown")
        .description("Minimum time between alerts in seconds.")
        .defaultValue(5)
        .range(0, 60)
        .sliderRange(0, 60)
        .visible(() -> chatAlerts.get() || soundAlerts.get())
        .build()
    );

    private final List<BlockTarget> blocks = new ArrayList<>();
    private final List<ItemEntity> items = new ArrayList<>();
    private ChunkPos anchor;
    private int scanTimer;
    private int lastAlertCount;
    private long lastAlertTime;

    protected ChunkScanEspModule(String name, String description) {
        super(WurstMeteorAddon.CATEGORY, name, description);
    }

    /** Whether there is anything to find in the current dimension. */
    protected abstract boolean isSupportedDimension();

    /** The lowest Y level that can contain matching blocks. */
    protected abstract int minScanY();

    protected abstract boolean matches(Block block, int y);

    protected boolean matches(ItemEntity item) {
        return false;
    }

    /** What the alerts call the results. */
    protected abstract String describeTargets();

    protected static Set<Block> toSet(List<Block> blocks) {
        return new ReferenceOpenHashSet<>(blocks);
    }

    protected void rescan() {
        scanTimer = 0;
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        reset();
    }

    private void reset() {
        blocks.clear();
        items.clear();
        anchor = null;
        scanTimer = 0;
        lastAlertCount = 0;
        lastAlertTime = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null || !isSupportedDimension()) {
            blocks.clear();
            items.clear();
            anchor = null;
            return;
        }

        updateAnchor();
        if (scanTimer-- <= 0) {
            scanTimer = blockScanInterval.get() - 1;
            scanBlocks();
        }

        items.clear();
        for (var entity : mc.level.entitiesForRendering()) {
            if (entity instanceof ItemEntity item && !item.getItem().isEmpty() && matches(item)) items.add(item);
        }

        sendAlerts();
    }

    private void updateAnchor() {
        ChunkPos playerChunk = mc.player.chunkPosition();
        if (anchor != null && (playerChunk.equals(anchor) || stickyArea.get()
            && Math.max(Math.abs(playerChunk.x() - anchor.x()), Math.abs(playerChunk.z() - anchor.z())) <= area.get())) return;

        anchor = playerChunk;
        scanTimer = 0;
    }

    private void scanBlocks() {
        List<LevelChunk> chunks = new ArrayList<>();
        int radius = area.get();
        for (int x = anchor.x() - radius; x <= anchor.x() + radius; x++) {
            for (int z = anchor.z() - radius; z <= anchor.z() + radius; z++) {
                LevelChunk chunk = mc.level.getChunkSource().getChunkNow(x, z);
                if (chunk != null) chunks.add(chunk);
            }
        }
        chunks.sort(Comparator.comparingInt(chunk -> chunk.getPos().distanceSquared(anchor)));

        int limit = blockRenderLimit.get() == 0 ? Integer.MAX_VALUE : blockRenderLimit.get();
        Long2ObjectMap<Block> found = new Long2ObjectLinkedOpenHashMap<>();
        for (LevelChunk chunk : chunks) {
            if (found.size() >= limit) break;
            scanChunk(chunk, found, limit);
        }

        blocks.clear();
        BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
        for (Long2ObjectMap.Entry<Block> entry : found.long2ObjectEntrySet()) {
            BlockPos pos = BlockPos.of(entry.getLongKey());
            // Faces between two results only clutter the screen.
            int excludeDir = 0;
            for (Direction direction : Direction.values()) {
                if (found.containsKey(neighbor.setWithOffset(pos, direction).asLong())) excludeDir |= Dir.get(direction);
            }
            blocks.add(new BlockTarget(pos, entry.getValue(), excludeDir));
        }
    }

    private void scanChunk(LevelChunk chunk, Long2ObjectMap<Block> found, int limit) {
        int minY = Math.max(minScanY(), chunk.getMinY());
        LevelChunkSection[] sections = chunk.getSections();

        for (int i = chunk.getSectionIndex(minY); i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
            int startY = Math.max(minY, baseY) - baseY;
            // Checks the palette first, which is a lot faster than looking at every block.
            if (section.hasOnlyAir() || !section.maybeHas(state -> matchesAnywhere(state, baseY + startY, baseY + 15))) continue;

            for (int y = startY; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        BlockState state = section.getBlockState(x, y, z);
                        if (state.isAir() || !matches(state.getBlock(), baseY + y)) continue;

                        found.put(BlockPos.asLong(chunk.getPos().getMinBlockX() + x, baseY + y, chunk.getPos().getMinBlockZ() + z), state.getBlock());
                        if (found.size() >= limit) return;
                    }
                }
            }
        }
    }

    private boolean matchesAnywhere(BlockState state, int minY, int maxY) {
        return !state.isAir() && (matches(state.getBlock(), minY) || matches(state.getBlock(), maxY));
    }

    private void sendAlerts() {
        int count = blocks.size() + items.size();
        if (count == lastAlertCount) return;

        if (count == 0 || !chatAlerts.get() && !soundAlerts.get()) {
            lastAlertCount = count;
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastAlertTime < alertCooldown.get() * 1000L) return;
        lastAlertTime = now;
        lastAlertCount = count;

        if (chatAlerts.get()) {
            Set<String> names = new LinkedHashSet<>();
            for (BlockTarget target : blocks) names.add(target.block().getName().getString());
            for (ItemEntity item : items) names.add(item.getItem().getHoverName().getString());
            String list = String.join(", ", names.stream().limit(MAX_NAMES_IN_ALERT).toList()) + (names.size() > MAX_NAMES_IN_ALERT ? ", ..." : ".");
            info("Found (highlight)%d(default) %s: %s", count, describeTargets(), list);
        }
        if (soundAlerts.get()) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.EXPERIENCE_ORB_PICKUP), 1.35f, 0.7f));
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (blocks.isEmpty() && items.isEmpty()) return;

        Color line = color.get();
        if (style.get().boxes()) {
            Color side = new Color(line).a(fillOpacity.get());
            ShapeMode shape = fillBoxes.get() ? ShapeMode.Both : ShapeMode.Lines;
            for (BlockTarget target : blocks) event.renderer.box(target.pos(), side, line, shape, target.excludeDir());
            for (ItemEntity item : items) event.renderer.box(itemBox(item, event.tickDelta), side, line, shape, 0);
        }

        if (style.get().tracers()) {
            Color tracer = tracerFlash.get() ? WorldRender.flash(line) : line;
            for (BlockTarget target : blocks) WorldRender.tracer(event, Vec3.atCenterOf(target.pos()), tracer);
            for (ItemEntity item : items) WorldRender.tracer(event, itemBox(item, event.tickDelta).getCenter(), tracer);
        }
    }

    private static AABB itemBox(ItemEntity item, float tickDelta) {
        return item.getBoundingBox().move(item.getPosition(tickDelta).subtract(item.position()));
    }

    @Override
    public String getInfoString() {
        int count = blocks.size() + items.size();
        return showCount.get() && count > 0 ? Integer.toString(count) : null;
    }
}
