package de.njlent.wurstmeteor.modules.world;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.events.entity.player.StartBreakingBlockEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

public class SilkOnlyModule extends Module {
    private static final long MESSAGE_COOLDOWN_MS = 1000;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<List<Block>> blocks = sgGeneral.add(new BlockListSetting.Builder()
        .name("blocks")
        .description("Blocks that can only be broken with Silk Touch.")
        .defaultValue(defaultBlocks())
        .build()
    );

    private final Setting<Boolean> autoSwap = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-swap")
        .description("Switches to a Silk Touch tool in your hotbar instead of refusing to break the block.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> allowSneaking = sgGeneral.add(new BoolSetting.Builder()
        .name("allow-while-sneaking")
        .description("Lets you break the blocks anyway while you are sneaking.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> chatMessage = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-message")
        .description("Prints a chat message when refusing to break a block.")
        .defaultValue(true)
        .build()
    );

    private BlockPos lastRefusedPos;
    private long lastRefusedTime;

    public SilkOnlyModule() {
        super(WurstMeteorAddon.CATEGORY, "silk-only", "Stops you from breaking certain blocks without Silk Touch.");
    }

    // Runs after modules like auto-tool have picked a tool.
    @EventHandler(priority = EventPriority.LOWEST)
    private void onStartBreakingBlock(StartBreakingBlockEvent event) {
        if (mc.player == null || mc.level == null || event.isCancelled() || mc.player.getAbilities().instabuild) return;
        if (allowSneaking.get() && mc.player.isShiftKeyDown()) return;

        Block block = mc.level.getBlockState(event.blockPos).getBlock();
        if (!blocks.get().contains(block) || hasSilkTouch(mc.player.getMainHandItem())) return;

        if (autoSwap.get()) {
            FindItemResult tool = InvUtils.findInHotbar(SilkOnlyModule::hasSilkTouch);
            if (tool.found() && !tool.isOffhand() && InvUtils.swap(tool.slot(), false)) return;
        }

        event.cancel();
        sendMessage(event.blockPos, block);
    }

    private void sendMessage(BlockPos pos, Block block) {
        if (!chatMessage.get()) return;

        long now = System.currentTimeMillis();
        if (pos.equals(lastRefusedPos) && now - lastRefusedTime < MESSAGE_COOLDOWN_MS) return;

        lastRefusedPos = pos.immutable();
        lastRefusedTime = now;
        warning("Refusing to break (highlight)%s(default). Use Silk Touch!", block.getName().getString());
    }

    private static boolean hasSilkTouch(ItemStack stack) {
        return Utils.hasEnchantment(stack, Enchantments.SILK_TOUCH);
    }

    private static List<Block> defaultBlocks() {
        List<Block> list = new ArrayList<>(List.of(Blocks.ENDER_CHEST, Blocks.BOOKSHELF, Blocks.AMETHYST_CLUSTER, Blocks.GLASS, Blocks.TINTED_GLASS, Blocks.GLASS_PANE));
        list.addAll(Blocks.STAINED_GLASS.asList());
        list.addAll(Blocks.STAINED_GLASS_PANE.asList());
        list.addAll(List.of(Blocks.GLOWSTONE, Blocks.SEA_LANTERN, Blocks.INFESTED_STONE));
        return list;
    }
}
