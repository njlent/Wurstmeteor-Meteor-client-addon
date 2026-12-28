package de.njlent.wurstmeteor.modules.world;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.BlockUpdateEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerRO;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

public class NewChunksModule extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    private final Setting<Style> style = sgGeneral.add(new EnumSetting.Builder<Style>()
        .name("style")
        .description("How chunk markers are rendered.")
        .defaultValue(Style.Outline)
        .build()
    );

    private final Setting<Show> show = sgGeneral.add(new EnumSetting.Builder<Show>()
        .name("show")
        .description("Which chunk classes to render.")
        .defaultValue(Show.Both)
        .build()
    );

    private final Setting<Boolean> showReasons = sgGeneral.add(new BoolSetting.Builder()
        .name("show-reasons")
        .description("Renders the flowing fluid that classified a chunk. Chunks detected by their palette have no block to show.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> showCounter = sgGeneral.add(new BoolSetting.Builder()
        .name("show-counter")
        .description("Shows counts in the module info string.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> logChunks = sgGeneral.add(new BoolSetting.Builder()
        .name("log-chunks")
        .description("Logs chunk discoveries in chat.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> altitude = sgRender.add(new IntSetting.Builder()
        .name("altitude")
        .description("Y level used for chunk markers.")
        .defaultValue(0)
        .range(-64, 320)
        .sliderRange(-64, 320)
        .build()
    );

    private final Setting<Integer> drawDistance = sgRender.add(new IntSetting.Builder()
        .name("draw-distance")
        .description("Chunk draw distance from player.")
        .defaultValue(32)
        .min(1)
        .sliderRange(4, 64)
        .build()
    );

    private final Setting<Double> opacity = sgRender.add(new DoubleSetting.Builder()
        .name("opacity")
        .description("Fill opacity for square style.")
        .defaultValue(0.75)
        .min(0.05)
        .sliderRange(0.05, 1.0)
        .build()
    );

    private final Setting<SettingColor> newChunkColor = sgRender.add(new ColorSetting.Builder()
        .name("new-chunks-color")
        .defaultValue(new SettingColor(255, 70, 70))
        .build()
    );

    private final Setting<SettingColor> oldChunkColor = sgRender.add(new ColorSetting.Builder()
        .name("old-chunks-color")
        .defaultValue(new SettingColor(90, 145, 255))
        .build()
    );

    private final Set<ChunkPos> newChunks = ConcurrentHashMap.newKeySet();
    private final Set<ChunkPos> oldChunks = ConcurrentHashMap.newKeySet();
    private final Set<ChunkPos> dontCheckAgain = ConcurrentHashMap.newKeySet();

    private final Set<BlockPos> newChunkReasons = ConcurrentHashMap.newKeySet();
    private final Set<BlockPos> oldChunkReasons = ConcurrentHashMap.newKeySet();

    private Level lastLevel;

    public NewChunksModule() {
        super(WurstMeteorAddon.CATEGORY, "new-chunks", "Detects likely new and old chunks using chunk palettes and flowing fluids.");
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        reset();
        lastLevel = null;
    }

    @Override
    public String getInfoString() {
        if (!showCounter.get()) return null;
        return newChunks.size() + "/" + oldChunks.size();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        resetOnLevelChange();
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        // Chunks outside the client's range are ignored by vanilla and show up here as an empty chunk at 0, 0.
        if (mc.level == null || event.chunk() == null || event.chunk().isEmpty()) return;

        // Chunks of a new level can arrive before the next tick. Scan right here, because fluids
        // that start flowing later would make a new chunk look old.
        resetOnLevelChange();
        checkLoadedChunk(event.chunk());
    }

    @EventHandler
    private void onBlockUpdate(BlockUpdateEvent event) {
        if (mc.level == null) return;
        resetOnLevelChange();

        if (!isFlowing(event.newState.getFluidState())) return;

        ChunkPos chunkPos = ChunkPos.containing(event.pos);
        if (newChunks.contains(chunkPos) || oldChunks.contains(chunkPos)) return;

        newChunks.add(chunkPos);
        newChunkReasons.add(event.pos.immutable());

        if (logChunks.get()) info("New chunk at %s, %s", chunkPos.x(), chunkPos.z());
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null || mc.level == null) return;

        Color newLine = new Color(newChunkColor.get()).a(255);
        Color newSide = new Color(newChunkColor.get()).a((int) (255 * opacity.get()));

        Color oldLine = new Color(oldChunkColor.get()).a(255);
        Color oldSide = new Color(oldChunkColor.get()).a((int) (255 * opacity.get()));

        if (show.get().includesNew()) {
            for (ChunkPos chunkPos : newChunks) {
                if (!isInRenderDistance(chunkPos)) continue;
                renderChunkMarker(event, chunkPos, newSide, newLine);
            }

            if (showReasons.get()) {
                for (BlockPos pos : newChunkReasons) {
                    if (!isInRenderDistance(ChunkPos.containing(pos))) continue;
                    event.renderer.box(pos, newSide, newLine, ShapeMode.Both, 0);
                }
            }
        }

        if (show.get().includesOld()) {
            for (ChunkPos chunkPos : oldChunks) {
                if (!isInRenderDistance(chunkPos)) continue;
                renderChunkMarker(event, chunkPos, oldSide, oldLine);
            }

            if (showReasons.get()) {
                for (BlockPos pos : oldChunkReasons) {
                    if (!isInRenderDistance(ChunkPos.containing(pos))) continue;
                    event.renderer.box(pos, oldSide, oldLine, ShapeMode.Both, 0);
                }
            }
        }
    }

    private void renderChunkMarker(Render3DEvent event, ChunkPos chunkPos, Color sideColor, Color lineColor) {
        int y = altitude.get();
        double minX = chunkPos.getMinBlockX();
        double maxX = chunkPos.getMaxBlockX() + 1;
        double minZ = chunkPos.getMinBlockZ();
        double maxZ = chunkPos.getMaxBlockZ() + 1;

        if (style.get() == Style.Outline) {
            event.renderer.boxLines(minX, y, minZ, maxX, y + 1, maxZ, lineColor, 0);
        } else {
            event.renderer.box(minX, y, minZ, maxX, y + 0.1, maxZ, sideColor, lineColor, ShapeMode.Both, 0);
        }
    }

    private void checkLoadedChunk(LevelChunk chunk) {
        ChunkPos chunkPos = chunk.getPos();
        if (newChunks.contains(chunkPos) || oldChunks.contains(chunkPos) || dontCheckAgain.contains(chunkPos)) return;

        // Generating a chunk can leave unused palette entries behind, which are gone once it was saved and reloaded.
        for (LevelChunkSection section : chunk.getSections()) {
            if (!hasUnusedEntry(section.getBiomes(), biome -> biome.is(Biomes.PLAINS))
                && !hasUnusedEntry(section.getStates(), state -> state.is(Blocks.AIR))) continue;

            newChunks.add(chunkPos);
            if (logChunks.get()) info("New chunk at %s, %s", chunkPos.x(), chunkPos.z());
            return;
        }

        // Fluids generate still and only start flowing later, so flowing fluids in the initial data mean an old chunk.
        BlockPos flowing = findFlowingFluid(chunk);
        if (flowing == null) {
            dontCheckAgain.add(chunkPos);
            return;
        }

        oldChunks.add(chunkPos);
        oldChunkReasons.add(flowing);
        if (logChunks.get()) info("Old chunk at %s, %s", chunkPos.x(), chunkPos.z());
    }

    private <T> boolean hasUnusedEntry(PalettedContainerRO<T> container, Predicate<T> predicate) {
        if (!container.maybeHas(predicate)) return false;

        // For the global palette this only visits entries that are in use, so it never counts as unused.
        AtomicBoolean inPalette = new AtomicBoolean();
        container.forEachInPalette(entry -> {
            if (predicate.test(entry)) inPalette.set(true);
        });
        if (!inPalette.get()) return false;

        AtomicBoolean used = new AtomicBoolean();
        container.count((entry, count) -> {
            if (predicate.test(entry)) used.set(true);
        });
        return !used.get();
    }

    private BlockPos findFlowingFluid(LevelChunk chunk) {
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section.hasOnlyAir() || !section.maybeHas(state -> isFlowing(state.getFluidState()))) continue;

            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (!isFlowing(section.getFluidState(x, y, z))) continue;
                        return new BlockPos(chunk.getPos().getMinBlockX() + x, chunk.getMinY() + i * 16 + y, chunk.getPos().getMinBlockZ() + z);
                    }
                }
            }
        }

        return null;
    }

    private boolean isFlowing(FluidState fluidState) {
        return !fluidState.isEmpty() && !fluidState.isSource();
    }

    private boolean isInRenderDistance(ChunkPos chunkPos) {
        ChunkPos playerChunk = ChunkPos.containing(mc.player.blockPosition());
        int dd = drawDistance.get();

        return Math.abs(chunkPos.x() - playerChunk.x()) <= dd && Math.abs(chunkPos.z() - playerChunk.z()) <= dd;
    }

    // Compares the level itself, since rejoining or switching servers can keep the same dimension.
    private void resetOnLevelChange() {
        if (lastLevel != mc.level) reset();
    }

    private void reset() {
        newChunks.clear();
        oldChunks.clear();
        dontCheckAgain.clear();

        newChunkReasons.clear();
        oldChunkReasons.clear();

        lastLevel = mc.level;
    }

    public enum Style {
        Outline,
        Square
    }

    public enum Show {
        Both,
        NewOnly,
        OldOnly;

        public boolean includesNew() {
            return this != OldOnly;
        }

        public boolean includesOld() {
            return this != NewOnly;
        }
    }
}
