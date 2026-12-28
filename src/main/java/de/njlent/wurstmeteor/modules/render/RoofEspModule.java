package de.njlent.wurstmeteor.modules.render;

import meteordevelopment.meteorclient.events.entity.DropItemsEvent;
import meteordevelopment.meteorclient.events.entity.EntityAddedEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class RoofEspModule extends ChunkScanEspModule {
    private static final int ROOF_Y = 128;
    private static final int LADDER_MIN_Y = 118;
    private static final long OWN_DROP_WINDOW_MS = 1500;
    private static final double OWN_DROP_DISTANCE = 3;

    private final Setting<Boolean> detectLowerLadders = sgGeneral.add(new BoolSetting.Builder()
        .name("detect-lower-ladders")
        .description("Also finds ladders between Y=118 and Y=127, which usually lead to the roof.")
        .defaultValue(true)
        .onChanged(value -> rescan())
        .build()
    );

    private final Setting<Boolean> ignoreNaturalBlocks = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-natural-roof-blocks")
        .description("Ignores mushrooms, which grow on the roof by themselves.")
        .defaultValue(true)
        .onChanged(value -> rescan())
        .build()
    );

    private final Setting<List<Block>> ignoredBlocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("ignored-blocks")
        .description("More blocks to ignore.")
        .onChanged(value -> {
            ignored = toSet(value);
            rescan();
        })
        .build()
    );

    private final Setting<Boolean> detectItems = sgGeneral.add(new BoolSetting.Builder()
        .name("detect-items")
        .description("Also finds dropped items.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> ignoreOwnDrops = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-own-drops")
        .description("Ignores items that you have dropped yourself.")
        .defaultValue(true)
        .visible(detectItems::get)
        .build()
    );

    private Set<Block> ignored = toSet(ignoredBlocks.get());
    private final Deque<Long> recentDrops = new ArrayDeque<>();
    private final Set<UUID> ownDrops = new HashSet<>();

    public RoofEspModule() {
        super("roof-esp", "Finds blocks and items on the Nether roof.");
    }

    @Override
    public void onDeactivate() {
        super.onDeactivate();
        recentDrops.clear();
        ownDrops.clear();
    }

    // The server doesn't tell who dropped an item, so items that appear in front of us right after dropping something count as ours.
    @EventHandler(priority = EventPriority.LOWEST)
    private void onDropItems(DropItemsEvent event) {
        if (!event.isCancelled() && !event.itemStack.isEmpty()) recentDrops.addLast(System.currentTimeMillis());
    }

    @EventHandler
    private void onEntityAdded(EntityAddedEvent event) {
        if (!(event.entity instanceof ItemEntity item) || mc.player == null) return;

        long now = System.currentTimeMillis();
        while (!recentDrops.isEmpty() && now - recentDrops.peekFirst() > OWN_DROP_WINDOW_MS) recentDrops.removeFirst();
        if (recentDrops.isEmpty() || item.position().distanceTo(mc.player.getEyePosition()) > OWN_DROP_DISTANCE) return;

        recentDrops.removeFirst();
        ownDrops.add(item.getUUID());
    }

    @Override
    protected boolean isSupportedDimension() {
        return mc.level.dimension() == Level.NETHER;
    }

    @Override
    protected int minScanY() {
        return detectLowerLadders.get() ? LADDER_MIN_Y : ROOF_Y;
    }

    @Override
    protected boolean matches(Block block, int y) {
        if (y < ROOF_Y) return block == Blocks.LADDER;
        return !(ignoreNaturalBlocks.get() && isMushroom(block)) && !ignored.contains(block);
    }

    @Override
    protected boolean matches(ItemEntity item) {
        if (!detectItems.get() || item.getY() < ROOF_Y || ignoreOwnDrops.get() && ownDrops.contains(item.getUUID())) return false;

        Block block = Block.byItem(item.getItem().getItem());
        return !(ignoreNaturalBlocks.get() && isMushroom(block)) && !(block != Blocks.AIR && ignored.contains(block));
    }

    private static boolean isMushroom(Block block) {
        return block == Blocks.RED_MUSHROOM || block == Blocks.BROWN_MUSHROOM;
    }

    @Override
    protected String describeTargets() {
        return "targets on the Nether roof";
    }
}
