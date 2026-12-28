package de.njlent.wurstmeteor.modules.world;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BrushableBlock;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.phys.BlockHitResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SusNoMoreModule extends Module {
    private static final long TARGET_TTL_MS = 2000;
    private static final int MAX_BREAK_TICKS = 100;

    public enum ListMode {
        /** Breaks the block if the revealed item is on the list. */
        Break,
        /** Breaks the block if the revealed item is not on the list. */
        Keep
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBreaking = settings.createGroup("Auto Break");

    private final Setting<Boolean> chatMessages = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-messages")
        .description("Tells you which item is hidden in the block.")
        .defaultValue(true)
        .build()
    );

    private final Setting<List<Item>> soundItems = sgGeneral.add(new ItemListSetting.Builder()
        .name("sound-items")
        .description("Plays a sound when one of these items is revealed.")
        .build()
    );

    private final Setting<List<Item>> autoBreakItems = sgBreaking.add(new ItemListSetting.Builder()
        .name("auto-break-items")
        .description("Decides which blocks are broken automatically once their item is revealed.")
        .build()
    );

    private final Setting<ListMode> listMode = sgBreaking.add(new EnumSetting.Builder<ListMode>()
        .name("list-mode")
        .description("Break: break the block if it contains one of the items. Keep: break it if it contains anything else.")
        .defaultValue(ListMode.Break)
        .build()
    );

    private final Setting<Boolean> breakEmpty = sgBreaking.add(new BoolSetting.Builder()
        .name("break-empty")
        .description("Also breaks blocks that turn out to be empty.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> rotate = sgBreaking.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Rotates towards the block while breaking it.")
        .defaultValue(false)
        .build()
    );

    /** Blocks that are being brushed, with the time of the last brush stroke. */
    private final Map<BlockPos, Long> brushed = new HashMap<>();
    private final Map<BlockPos, ItemStack> revealed = new HashMap<>();
    private BlockPos breakTarget;
    private int breakTicks;
    private int previousSlot = -1;

    public SusNoMoreModule() {
        super(WurstMeteorAddon.CATEGORY, "sus-no-more", "Reveals the item in suspicious sand and gravel on the first brush stroke, and can break unwanted ones.");
    }

    @Override
    public void onDeactivate() {
        finishBreaking();
        brushed.clear();
        revealed.clear();
    }

    @EventHandler
    private void onPacketReceived(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundBlockEntityDataPacket packet) || packet.getType() != BlockEntityTypes.BRUSHABLE_BLOCK) return;

        mc.execute(() -> onBrushableData(packet.getPos(), packet.getTag()));
    }

    private void onBrushableData(BlockPos pos, CompoundTag tag) {
        if (mc.level == null || mc.player == null || !brushed.containsKey(pos)) return;

        ItemStack stack = tag.read("item", ItemStack.CODEC, mc.level.registryAccess().createSerializationContext(NbtOps.INSTANCE)).orElse(ItemStack.EMPTY);
        // Every brush stroke sends the item again.
        ItemStack known = revealed.put(pos, stack);
        if (known != null && ItemStack.matches(known, stack)) return;

        boolean shouldBreak = stack.isEmpty() ? breakEmpty.get() : autoBreakItems.get().contains(stack.getItem()) == (listMode.get() == ListMode.Break);
        if (chatMessages.get()) report(stack, tag, shouldBreak);
        if (!stack.isEmpty() && soundItems.get().contains(stack.getItem())) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.EXPERIENCE_ORB_PICKUP), 1.2f, 1));
        }
        if (shouldBreak) startBreaking(pos);
    }

    private void report(ItemStack stack, CompoundTag tag, boolean shouldBreak) {
        if (stack.isEmpty()) {
            // An item that this version of the game doesn't know, for example on a modded server.
            String id = tag.getCompound("item").flatMap(item -> item.getString("id")).orElse(null);
            if (id == null) info("There is nothing in this block.");
            else info("Found an unknown item: (highlight)%s(default).", id);
            return;
        }

        MutableComponent message = Component.literal("Found ").append(stack.getHoverName().copy());
        if (stack.getCount() > 1) message.append(" x" + stack.getCount());
        info(message.append(shouldBreak ? ", breaking the block." : "."));
    }

    private void startBreaking(BlockPos pos) {
        if (breakTarget != null) return;

        FindItemResult shovel = InvUtils.findInHotbar(stack -> stack.is(ItemTags.SHOVELS));
        if (!shovel.found() || shovel.isOffhand()) {
            warning("There is no shovel in your hotbar to break the block.");
            return;
        }

        previousSlot = mc.player.getInventory().getSelectedSlot();
        InvUtils.swap(shovel.slot(), false);
        breakTarget = pos;
        breakTicks = 0;
    }

    private void finishBreaking() {
        if (breakTarget != null && mc.player != null && previousSlot != -1) InvUtils.swap(previousSlot, false);
        breakTarget = null;
        previousSlot = -1;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        long now = System.currentTimeMillis();
        if (mc.player.isUsingItem() && mc.player.getUseItem().is(Items.BRUSH) && mc.hitResult instanceof BlockHitResult hit
            && mc.level.getBlockState(hit.getBlockPos()).getBlock() instanceof BrushableBlock) {
            brushed.put(hit.getBlockPos().immutable(), now);
        }
        brushed.values().removeIf(time -> now - time > TARGET_TTL_MS);
        revealed.keySet().removeIf(pos -> !(mc.level.getBlockState(pos).getBlock() instanceof BrushableBlock));

        if (breakTarget != null) continueBreaking();
    }

    private void continueBreaking() {
        boolean done = !(mc.level.getBlockState(breakTarget).getBlock() instanceof BrushableBlock);
        if (done || ++breakTicks > MAX_BREAK_TICKS || !mc.player.isWithinBlockInteractionRange(breakTarget, 0)) {
            finishBreaking();
            return;
        }

        if (!rotate.get()) {
            BlockUtils.breakBlock(breakTarget, true);
            return;
        }
        BlockPos target = breakTarget;
        Rotations.rotate(Rotations.getYaw(target), Rotations.getPitch(target), () -> BlockUtils.breakBlock(target, true));
    }
}
