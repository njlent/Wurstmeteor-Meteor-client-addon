package de.njlent.wurstmeteor.modules.misc.chestsearch;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A container and what was in it when it was last open. */
public final class SavedContainer {
    public enum Kind {
        Chest("Chests"),
        Barrel("Barrels"),
        ShulkerBox("Shulker boxes"),
        EnderChest("Ender chest"),
        Other("Other");

        public final String label;

        Kind(String label) {
            this.label = label;
        }

        static Kind of(Block block) {
            if (block instanceof ChestBlock) return Chest;
            if (block instanceof BarrelBlock) return Barrel;
            if (block instanceof ShulkerBoxBlock) return ShulkerBox;
            if (block instanceof EnderChestBlock) return EnderChest;
            return Other;
        }
    }

    String dimension;
    String block;
    /** The corners of the container. They only differ for double chests. */
    BlockPos min;
    BlockPos max;
    /** The block that was clicked. */
    BlockPos pos;
    int slots;
    long lastSeen;
    /** The name the container was given in an anvil, null if it has none. */
    String title;
    /** The name and note from the user, null if there are none. */
    String name;
    String note;
    List<SavedStack> items;
    long waypointUntil;
    long highlightUntil;

    transient Set<Integer> selectedSlots = new HashSet<>();
    private transient Block blockType;

    SavedContainer() {
    }

    /** A copy of everything that gets saved. The items are immutable, so it can be written on another thread. */
    SavedContainer copy() {
        SavedContainer copy = new SavedContainer();
        copy.dimension = dimension;
        copy.block = block;
        copy.min = min;
        copy.max = max;
        copy.pos = pos;
        copy.slots = slots;
        copy.lastSeen = lastSeen;
        copy.title = title;
        copy.name = name;
        copy.note = note;
        copy.items = items;
        copy.waypointUntil = waypointUntil;
        copy.highlightUntil = highlightUntil;
        return copy;
    }

    boolean isValid() {
        return dimension != null && block != null && Identifier.tryParse(block) != null && min != null && max != null && pos != null && slots > 0 && items != null && items.stream().allMatch(stack -> stack != null && stack.isValid());
    }

    public Block block() {
        if (blockType == null) {
            Identifier id = Identifier.tryParse(block);
            blockType = id == null ? null : BuiltInRegistries.BLOCK.getValue(id);
        }
        return blockType;
    }

    void setBlock(Block block) {
        this.block = BuiltInRegistries.BLOCK.getKey(block).toString();
        blockType = block;
    }

    public Kind kind() {
        return Kind.of(block());
    }

    /** Whether a block could still be this container. */
    boolean matches(BlockState state) {
        Kind kind = Kind.of(state.getBlock());
        return kind == kind() && (kind != Kind.Other || state.is(block()));
    }

    public boolean isDouble() {
        return !min.equals(max);
    }

    public String blockName() {
        String name = block().getName().getString();
        return isDouble() ? "Large " + name : name;
    }

    public String displayName() {
        if (name != null) return name;
        return title != null ? title : blockName();
    }

    public ItemStack icon() {
        ItemStack icon = new ItemStack(block());
        return icon.isEmpty() ? new ItemStack(Items.CHEST) : icon;
    }

    public int columns() {
        return switch (slots) {
            case 3, 9, 10 -> 3;
            case 5 -> 5;
            default -> 9;
        };
    }

    public int itemCount() {
        int count = 0;
        for (SavedStack stack : items) count += stack.count();
        return count;
    }

    public AABB box() {
        return new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
    }

    public Vec3 center() {
        return box().getCenter();
    }

    /** What the search can find, except for the items. */
    String text() {
        String text = String.join("\n", dimension, block, blockName(), title == null ? "" : title, name == null ? "" : name, note == null ? "" : note, pos.toShortString());
        return SearchQuery.normalize(text);
    }

    public BlockPos position() {
        return pos;
    }

    /** Slots to highlight when the container is opened. */
    public Set<Integer> selectedSlots() {
        return selectedSlots;
    }

    public boolean hasWaypoint() {
        return waypointUntil > System.currentTimeMillis();
    }

    /** @param duration in milliseconds, 0 = unlimited */
    public void setWaypoint(boolean visible, long duration) {
        waypointUntil = visible ? expiry(duration) : 0;
    }

    public boolean isHighlighted() {
        return highlightUntil > System.currentTimeMillis();
    }

    /** @param duration in milliseconds, 0 = unlimited */
    public void setHighlighted(boolean highlighted, long duration) {
        highlightUntil = highlighted ? expiry(duration) : 0;
    }

    private static long expiry(long duration) {
        return duration == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + duration;
    }
}
