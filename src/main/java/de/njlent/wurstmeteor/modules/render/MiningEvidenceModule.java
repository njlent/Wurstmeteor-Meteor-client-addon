package de.njlent.wurstmeteor.modules.render;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import de.njlent.wurstmeteor.util.DropTrailFinder;
import de.njlent.wurstmeteor.util.WorldRender;
import meteordevelopment.meteorclient.events.entity.player.BreakBlockEvent;
import meteordevelopment.meteorclient.events.entity.player.StartBreakingBlockEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class MiningEvidenceModule extends Module {
    private static final int INFINITE_LIFETIME = 121;
    private static final int SCAN_INTERVAL = 5;
    // Freshly mined blocks and items that are still flying around say nothing.
    private static final int MIN_DROP_AGE_TICKS = 60;
    private static final long RECENT_BREAK_WINDOW_MS = 8000;
    private static final int RECENT_BREAK_LIMIT = 64;
    private static final double RECENT_BREAK_RADIUS = 5;

    private record Trail(ResourceKey<Level> dimension, List<Vec3> points, Set<BlockPos> signature, long found) {
        private boolean isNear(Vec3 pos, double distance) {
            return points.stream().anyMatch(point -> point.closerThan(pos, distance));
        }
    }

    private record RecentBreak(BlockPos pos, long time) {
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgLines = settings.createGroup("Lines");
    private final SettingGroup sgMarkers = settings.createGroup("Markers");
    private final SettingGroup sgTracers = settings.createGroup("Tracers");

    private final Setting<Double> joinDistance = sgGeneral.add(new DoubleSetting.Builder()
        .name("join-distance")
        .description("How far two items can be apart to belong to the same tunnel.")
        .defaultValue(6)
        .range(2, 24)
        .sliderRange(2, 24)
        .onChanged(value -> rebuild())
        .build()
    );

    private final Setting<Integer> minDrops = sgGeneral.add(new IntSetting.Builder()
        .name("min-drops-in-line")
        .description("How many items a tunnel needs at least.")
        .defaultValue(3)
        .range(2, 12)
        .sliderRange(2, 12)
        .onChanged(value -> rebuild())
        .build()
    );

    private final Setting<Integer> maxDetectY = sgGeneral.add(new IntSetting.Builder()
        .name("max-detect-y")
        .description("Only items at or below this height count.")
        .defaultValue(64)
        .range(-64, 320)
        .sliderRange(-64, 320)
        .onChanged(value -> rebuild())
        .build()
    );

    private final Setting<Integer> scanDistance = sgGeneral.add(new IntSetting.Builder()
        .name("scan-distance")
        .description("How far away items can be.")
        .defaultValue(96)
        .range(16, 256)
        .sliderRange(16, 256)
        .onChanged(value -> rebuild())
        .build()
    );

    private final Setting<Integer> ownActivityRadius = sgGeneral.add(new IntSetting.Builder()
        .name("own-activity-radius")
        .description("Ignores items this close to you, because they are probably your own.")
        .defaultValue(12)
        .range(0, 64)
        .sliderRange(0, 32)
        .build()
    );

    private final Setting<List<Item>> ignoredItems = sgGeneral.add(new ItemListSetting.Builder()
        .name("ignored-items")
        .description("Items that don't count, for example mob drops.")
        .onChanged(value -> rebuild())
        .build()
    );

    private final Setting<Integer> lifetime = sgGeneral.add(new IntSetting.Builder()
        .name("evidence-lifetime")
        .description("How many minutes a tunnel is remembered after its items are gone. 121 for infinite.")
        .defaultValue(30)
        .range(1, INFINITE_LIFETIME)
        .sliderRange(1, INFINITE_LIFETIME)
        .build()
    );

    private final Setting<Integer> renderDistance = sgGeneral.add(new IntSetting.Builder()
        .name("render-distance")
        .description("How far away tunnels are drawn.")
        .defaultValue(96)
        .range(16, 512)
        .sliderRange(16, 512)
        .build()
    );

    private final Setting<Boolean> chatAlerts = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-alerts")
        .description("Sends a chat message when a new tunnel is found.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> showLines = sgLines.add(new BoolSetting.Builder()
        .name("show-lines")
        .description("Connects the items of a tunnel with a line.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> lineColor = sgLines.add(new ColorSetting.Builder()
        .name("line-color")
        .description("Color of the lines and of the marker outlines.")
        .defaultValue(new SettingColor(255, 196, 64, 208))
        .build()
    );

    private final Setting<Double> lineWidth = sgLines.add(new DoubleSetting.Builder()
        .name("line-width")
        .description("Width of the lines in pixels.")
        .defaultValue(2)
        .range(0.5, 8)
        .sliderRange(0.5, 8)
        .visible(showLines::get)
        .build()
    );

    private final Setting<Double> linePointSpacing = sgLines.add(new DoubleSetting.Builder()
        .name("line-point-spacing")
        .description("Skips items that are closer than this to the previous one, which makes the line smoother.")
        .defaultValue(1.5)
        .range(0.25, 8)
        .sliderRange(0.25, 8)
        .visible(showLines::get)
        .build()
    );

    private final Setting<Integer> maxLinePoints = sgLines.add(new IntSetting.Builder()
        .name("max-line-points")
        .description("Maximum number of points per line.")
        .defaultValue(48)
        .range(8, 256)
        .sliderRange(8, 256)
        .visible(showLines::get)
        .build()
    );

    private final Setting<Boolean> showMarkers = sgMarkers.add(new BoolSetting.Builder()
        .name("show-markers")
        .description("Marks every item of a tunnel with a box.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> pointColor = sgMarkers.add(new ColorSetting.Builder()
        .name("point-color")
        .description("Color of the marker boxes.")
        .defaultValue(new SettingColor(255, 220, 120, 96))
        .visible(showMarkers::get)
        .build()
    );

    private final Setting<Double> markerSize = sgMarkers.add(new DoubleSetting.Builder()
        .name("marker-size")
        .description("Size of the marker boxes.")
        .defaultValue(0.4)
        .range(0.1, 2)
        .sliderRange(0.1, 2)
        .visible(showMarkers::get)
        .build()
    );

    private final Setting<Boolean> showTracers = sgTracers.add(new BoolSetting.Builder()
        .name("show-tracers")
        .description("Draws a tracer to the closest end of each tunnel.")
        .defaultValue(false)
        .build()
    );

    private final Setting<SettingColor> tracerColor = sgTracers.add(new ColorSetting.Builder()
        .name("tracer-color")
        .description("Color of the tracers.")
        .defaultValue(new SettingColor(255, 64, 64, 208))
        .visible(showTracers::get)
        .build()
    );

    private final Setting<Double> tracerWidth = sgTracers.add(new DoubleSetting.Builder()
        .name("tracer-width")
        .description("Width of the tracers in pixels.")
        .defaultValue(1.5)
        .range(0.5, 8)
        .sliderRange(0.5, 8)
        .visible(showTracers::get)
        .build()
    );

    private final Setting<Boolean> tracerFlash = sgTracers.add(new BoolSetting.Builder()
        .name("tracer-flash")
        .description("Lets tracers fade in and out.")
        .defaultValue(false)
        .visible(showTracers::get)
        .build()
    );

    private final List<Trail> trails = new ArrayList<>();
    private final Deque<RecentBreak> recentBreaks = new ArrayDeque<>();
    private Set<BlockPos> lastDrops = Set.of();
    private boolean rebuildPending;
    private int timer;

    public MiningEvidenceModule() {
        super(WurstMeteorAddon.CATEGORY, "mining-evidence", "Finds tunnels that other players have dug by looking for rows of items they left behind.");
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WButton clear = theme.button("Forget All Tunnels");
        clear.action = this::reset;
        return clear;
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
        trails.clear();
        recentBreaks.clear();
        lastDrops = Set.of();
        rebuildPending = false;
        timer = 0;
    }

    /** Looks at everything in range again, because the old results were found with different settings. */
    private void rebuild() {
        rebuildPending = true;
    }

    @EventHandler
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        addRecentBreak(event.blockPos);
    }

    @EventHandler
    private void onBreakBlock(BreakBlockEvent event) {
        addRecentBreak(event.blockPos);
    }

    private void addRecentBreak(BlockPos pos) {
        recentBreaks.addLast(new RecentBreak(pos.immutable(), System.currentTimeMillis()));
        if (recentBreaks.size() > RECENT_BREAK_LIMIT) recentBreaks.removeFirst();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null || --timer > 0) return;
        timer = SCAN_INTERVAL;

        long now = System.currentTimeMillis();
        recentBreaks.removeIf(recent -> now - recent.time() > RECENT_BREAK_WINDOW_MS);
        if (lifetime.get() < INFINITE_LIFETIME) trails.removeIf(trail -> now - trail.found() > lifetime.get() * 60_000L);

        List<Vec3> drops = findDrops();
        Set<BlockPos> signature = toSignature(drops);
        if (rebuildPending) {
            rebuildPending = false;
            trails.removeIf(trail -> trail.dimension() == mc.level.dimension() && trail.isNear(mc.player.position(), scanDistance.get() + joinDistance.get()));
        } else if (signature.equals(lastDrops)) return;
        lastDrops = signature;

        DropTrailFinder finder = new DropTrailFinder(joinDistance.get(), minDrops.get(), pos -> mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty());
        for (List<Vec3> points : finder.find(drops)) addTrail(points, now);
    }

    private void addTrail(List<Vec3> points, long now) {
        Trail trail = new Trail(mc.level.dimension(), points, toSignature(points), now);
        // Items load and despawn one after another, so the same tunnel is found several times.
        for (Trail other : trails) {
            if (other.dimension() == trail.dimension() && other.signature().containsAll(trail.signature())) return;
        }
        boolean extended = trails.removeIf(other -> other.dimension() == trail.dimension() && trail.signature().containsAll(other.signature()));
        trails.add(trail);

        if (chatAlerts.get() && !extended) {
            BlockPos pos = BlockPos.containing(points.getFirst());
            info("Found a tunnel with (highlight)%d(default) items at (highlight)%d, %d, %d(default).", points.size(), pos.getX(), pos.getY(), pos.getZ());
        }
    }

    private static Set<BlockPos> toSignature(List<Vec3> points) {
        return points.stream().map(DropTrailFinder::quantize).collect(Collectors.toSet());
    }

    private List<Vec3> findDrops() {
        List<Vec3> drops = new ArrayList<>();
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity item) || item.tickCount < MIN_DROP_AGE_TICKS || item.getItem().isEmpty()) continue;
            if (ignoredItems.get().contains(item.getItem().getItem())) continue;

            Vec3 pos = item.position().add(0, 0.15, 0);
            if (pos.y <= maxDetectY.get() && pos.closerThan(mc.player.position(), scanDistance.get()) && !isOwnActivity(pos)) drops.add(pos);
        }
        return drops;
    }

    private boolean isOwnActivity(Vec3 pos) {
        return pos.closerThan(mc.player.position(), ownActivityRadius.get())
            || recentBreaks.stream().anyMatch(recent -> Vec3.atCenterOf(recent.pos()).closerThan(pos, RECENT_BREAK_RADIUS));
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (mc.level == null || mc.player == null) return;

        Vec3 eyes = mc.player.getEyePosition(event.tickDelta);
        int distance = renderDistance.get();
        for (Trail trail : trails) {
            if (trail.dimension() != mc.level.dimension()) continue;

            List<Vec3> visible = trail.points().stream().filter(point -> point.closerThan(eyes, distance)).toList();
            if (visible.isEmpty()) continue;

            if (showLines.get()) {
                List<Vec3> line = simplify(visible);
                for (int i = 1; i < line.size(); i++) WorldRender.line(event, line.get(i - 1), line.get(i), lineWidth.get(), lineColor.get());
            }
            if (showMarkers.get()) {
                for (Vec3 point : visible) {
                    event.renderer.box(AABB.ofSize(point, markerSize.get(), markerSize.get(), markerSize.get()), pointColor.get(), lineColor.get(), ShapeMode.Both, 0);
                }
            }
            if (showTracers.get()) {
                Vec3 first = trail.points().getFirst();
                Vec3 last = trail.points().getLast();
                Color color = tracerFlash.get() ? WorldRender.flash(tracerColor.get()) : tracerColor.get();
                WorldRender.tracer(event, first.distanceToSqr(eyes) <= last.distanceToSqr(eyes) ? first : last, tracerWidth.get(), color);
            }
        }
    }

    private List<Vec3> simplify(List<Vec3> points) {
        List<Vec3> result = new ArrayList<>(List.of(points.getFirst()));
        for (Vec3 point : points.subList(1, points.size())) {
            if (point == points.getLast() || !point.closerThan(result.getLast(), linePointSpacing.get())) result.add(point);
        }

        int max = maxLinePoints.get();
        if (result.size() <= max) return result;

        List<Vec3> reduced = new ArrayList<>();
        for (int i = 0; i < max; i++) reduced.add(result.get((int) Math.round(i * (result.size() - 1.0) / (max - 1.0))));
        return reduced;
    }

    @Override
    public String getInfoString() {
        return trails.isEmpty() ? null : Integer.toString(trails.size());
    }
}
