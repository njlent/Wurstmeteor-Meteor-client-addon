package de.njlent.wurstmeteor.modules.misc.chestsearch;

import de.njlent.wurstmeteor.modules.misc.ChestSearchModule;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.ArrayList;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Finds out which block an open menu belongs to and records what's in it. */
public final class ContainerRecorder {
    private static final int ENDER_CHEST_SLOTS = 27;
    private static final long CLICK_TIMEOUT_MS = 5000;

    /** The container block that was clicked last. */
    private record Target(BlockState state, BlockPos min, BlockPos max, BlockPos pos, int slots, long time) {
        boolean isExpired() {
            return System.currentTimeMillis() - time > CLICK_TIMEOUT_MS;
        }
    }

    /** An open container. */
    private static final class Session {
        final Target target;
        final ContainerStorage storage = ContainerStorage.get();
        final String dimension = ContainerStorage.currentDimension();
        final AbstractContainerMenu menu;
        final List<Slot> slots;
        final ItemStack[] seen;
        final SavedStack[] saved;
        String title;
        SavedContainer container;
        boolean recording;
        boolean isNew;

        Session(Target target, AbstractContainerMenu menu, List<Slot> slots) {
            this.target = target;
            this.menu = menu;
            this.slots = slots;
            seen = new ItemStack[slots.size()];
            saved = new SavedStack[slots.size()];
        }
    }

    private final ChestSearchModule module;
    private Target target;
    private Session session;

    public ContainerRecorder(ChestSearchModule module) {
        this.module = module;
    }

    public void reset() {
        target = null;
        session = null;
    }

    public void onBlockClicked(BlockPos pos) {
        target = findTarget(pos);
    }

    /** Whatever opens next has nothing to do with the last click. */
    public void forgetClick() {
        target = null;
    }

    private Target findTarget(BlockPos pos) {
        BlockEntity blockEntity = mc.level.getBlockEntity(pos);
        if (blockEntity == null || !module.isRecorded(blockEntity.getType())) return null;

        BlockState state = mc.level.getBlockState(pos);
        int slots;
        if (blockEntity instanceof Container container) slots = container.getContainerSize();
        else if (state.getBlock() instanceof EnderChestBlock) slots = ENDER_CHEST_SLOTS;
        else return null;

        BlockPos other = pos;
        if (state.getBlock() instanceof ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            other = ChestBlock.getConnectedBlockPos(pos, state);
            slots *= 2;
        }
        return new Target(state, BlockPos.min(pos, other), BlockPos.max(pos, other), pos.immutable(), slots, System.currentTimeMillis());
    }

    /** Called when the server has sent the contents of a menu. */
    public void onContents(int containerId) {
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == mc.player.inventoryMenu || menu.containerId != containerId || session != null && session.menu == menu) return;

        finish();
        Target target = this.target;
        this.target = null;
        if (target == null || target.isExpired()) return;

        List<Slot> slots = containerSlots(menu, target.slots);
        if (slots == null) return;

        session = new Session(target, menu, slots);
        if (mc.gui.screen() instanceof AbstractContainerScreen<?> screen && screen.getMenu() == menu) session.title = customTitle(screen.getTitle());
        session.container = session.storage.find(describe(session));
        session.isNew = session.container == null;
        if (session.container != null) module.onOpened(session.container);
        if (module.recordsAutomatically()) scan();
    }

    /** The slots of the container, null if the menu can't be the one of the block. Some servers open their own menus. */
    private static List<Slot> containerSlots(AbstractContainerMenu menu, int expected) {
        List<Slot> slots = new ArrayList<>();
        for (Slot slot : menu.slots) {
            if (!(slot.container instanceof Inventory)) slots.add(slot);
        }

        // The crafter has a slot for the preview of the result at the end.
        if (slots.size() == expected + 1 && slots.getLast().isFake()) slots.removeLast();
        return slots.size() == expected ? slots : null;
    }

    private static String customTitle(Component title) {
        return title.getContents() instanceof TranslatableContents || title.getString().isBlank() ? null : title.getString();
    }

    /** Whether the contents of the menu can be recorded, but aren't yet. */
    public boolean canScan(AbstractContainerMenu menu) {
        return session != null && session.menu == menu && !session.recording;
    }

    /** Records the open container and keeps it up to date until it's closed. */
    public void scan() {
        if (session == null) return;
        session.recording = true;
        if (session.isNew) module.checkLoot(session.target.min, session.target.max, session.slots.stream().map(Slot::getItem).toList());
        update();
    }

    public void tick() {
        if (session == null) return;
        if (mc.player.containerMenu != session.menu) finish();
        else if (session.recording) update();
    }

    private void finish() {
        if (session == null) return;
        // The menu still has everything that was changed right before it was closed. After switching to another server it's too late to save it.
        if (session.recording && session.storage == ContainerStorage.get()) {
            update();
            if (session.container != null) module.onRecorded(session.container);
        }
        session = null;
    }

    private void update() {
        ContainerStorage storage = session.storage;
        boolean changed = false;
        for (int i = 0; i < session.slots.size(); i++) {
            ItemStack stack = session.slots.get(i).getItem();
            if (session.seen[i] != null && ItemStack.matches(stack, session.seen[i])) continue;
            session.seen[i] = stack.copy();
            session.saved[i] = stack.isEmpty() ? null : SavedStack.of(i, stack, storage.ops());
            changed = true;
        }
        if (!changed) return;

        SavedContainer scanned = describe(session);
        for (SavedStack stack : session.saved) {
            if (stack != null) scanned.items.add(stack);
        }

        SavedContainer known = storage.find(scanned);
        if (scanned.items.isEmpty() && !module.keepsEmpty() && (known == null || known.name == null && known.note == null)) {
            if (known != null) storage.remove(known);
            session.container = null;
            module.log("Removed empty container at {}", scanned.pos.toShortString());
            return;
        }

        session.container = storage.put(scanned);
        module.log("Recorded {} at {} with {} stacks", scanned.blockName(), scanned.pos.toShortString(), scanned.items.size());
    }

    private static SavedContainer describe(Session session) {
        SavedContainer container = new SavedContainer();
        container.dimension = session.dimension;
        container.setBlock(session.target.state.getBlock());
        container.min = session.target.min;
        container.max = session.target.max;
        container.pos = session.target.pos;
        container.slots = session.slots.size();
        container.title = session.title;
        container.lastSeen = System.currentTimeMillis();
        container.items = new ArrayList<>();
        return container;
    }

    /** The slots of the open menu that should be highlighted. Slots can be removed from the container's selection. */
    public SavedContainer openContainer(AbstractContainerMenu menu) {
        return session != null && session.menu == menu ? session.container : null;
    }

    public Slot openSlot(int index) {
        return session != null && index < session.slots.size() ? session.slots.get(index) : null;
    }
}
