package de.njlent.wurstmeteor.modules.misc;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.GrindstoneScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class AutoDisenchantModule extends Module {
    private static final int PLAYER_SLOTS_START = 3;
    private static final int HOTBAR_SIZE = 9;
    private static final int BUTTON_WIDTH = 80;
    private static final int BUTTON_HEIGHT = 14;

    private enum Step {
        ClearInputs,
        PickUp,
        Place,
        WaitForResult,
        PutBack
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> includeHotbar = sgGeneral.add(new BoolSetting.Builder()
        .name("include-hotbar")
        .description("Also disenchants items in your hotbar.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> showButton = sgGeneral.add(new BoolSetting.Builder()
        .name("show-button")
        .description("Shows a button in the grindstone. If disabled, disenchanting starts as soon as you open the grindstone.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> clickDelay = sgGeneral.add(new IntSetting.Builder()
        .name("click-delay")
        .description("Delay between clicks in milliseconds.")
        .defaultValue(150)
        .range(0, 500)
        .sliderRange(0, 500)
        .build()
    );

    private final Setting<Integer> outputWait = sgGeneral.add(new IntSetting.Builder()
        .name("output-wait")
        .description("How long to wait for the grindstone to produce a result, in milliseconds.")
        .defaultValue(600)
        .range(100, 2000)
        .sliderRange(100, 2000)
        .build()
    );

    private final Setting<List<Item>> ignoredItems = sgGeneral.add(new ItemListSetting.Builder()
        .name("ignored-items")
        .description("Items that are never disenchanted.")
        .build()
    );

    private final Setting<Boolean> skipNamed = sgGeneral.add(new BoolSetting.Builder()
        .name("skip-named")
        .description("Leaves items with a custom name alone.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> keepSlot = sgGeneral.add(new BoolSetting.Builder()
        .name("keep-slot")
        .description("Puts items back into the slot they came from.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> closeWhenDone = sgGeneral.add(new BoolSetting.Builder()
        .name("close-when-done")
        .description("Closes the grindstone after everything has been disenchanted.")
        .defaultValue(false)
        .build()
    );

    private final Set<Integer> failedSlots = new HashSet<>();
    private GrindstoneScreen lastScreen;
    private Button button;
    private boolean running;
    private Step step;
    private int sourceSlot;
    private int disenchanted;
    private long nextClick;
    private long resultDeadline;

    public AutoDisenchantModule() {
        super(WurstMeteorAddon.CATEGORY, "auto-disenchant", "Disenchants everything in your inventory when you use a grindstone.");
    }

    @Override
    public void onDeactivate() {
        if (running && mc.gui.screen() == lastScreen) stop();
        running = false;
        lastScreen = null;
        button = null;
    }

    /** Returns the button for the grindstone screen, or null if it should not have one. */
    public Button createButton(GrindstoneScreen screen, int right, int top) {
        if (!isActive() || !showButton.get()) return null;

        button = Button.builder(buttonText(), pressed -> {
            if (running) stop();
            else start(screen);
        }).bounds(right - BUTTON_WIDTH - 7, top + 55, BUTTON_WIDTH, BUTTON_HEIGHT).build();
        return button;
    }

    private Component buttonText() {
        return Component.literal(running ? "Stop" : "Disenchant all");
    }

    private void start(GrindstoneScreen screen) {
        if (mc.player == null || !screen.getMenu().getCarried().isEmpty()) return;

        lastScreen = screen;
        running = true;
        step = Step.ClearInputs;
        disenchanted = 0;
        nextClick = 0;
        failedSlots.clear();
        updateButton();
    }

    /** Puts everything back that is still in the grindstone or on the cursor. */
    private void stop() {
        GrindstoneMenu menu = lastScreen.getMenu();
        if (!menu.getCarried().isEmpty()) click(sourceSlot, ContainerInput.PICKUP);
        if (menu.getSlot(GrindstoneMenu.INPUT_SLOT).hasItem()) click(GrindstoneMenu.INPUT_SLOT, ContainerInput.QUICK_MOVE);
        finish();
    }

    private void finish() {
        running = false;
        updateButton();
        if (disenchanted > 0) info("Disenchanted (highlight)%d(default) item%s.", disenchanted, disenchanted == 1 ? "" : "s");
    }

    private void updateButton() {
        if (button != null) button.setMessage(buttonText());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null) return;

        if (!(mc.gui.screen() instanceof GrindstoneScreen screen)) {
            running = false;
            lastScreen = null;
            button = null;
            return;
        }

        if (screen != lastScreen) {
            running = false;
            lastScreen = screen;
            if (!showButton.get()) start(screen);
        }

        // The delay can be shorter than a tick.
        while (running && System.currentTimeMillis() >= nextClick) {
            if (!runStep(screen.getMenu())) break;
        }
    }

    /** Returns false if there is nothing left to do in this tick. */
    private boolean runStep(GrindstoneMenu menu) {
        switch (step) {
            case ClearInputs -> {
                int occupied = menu.getSlot(GrindstoneMenu.INPUT_SLOT).hasItem() ? GrindstoneMenu.INPUT_SLOT : GrindstoneMenu.ADDITIONAL_SLOT;
                if (!menu.getSlot(occupied).hasItem()) {
                    step = Step.PickUp;
                    return true;
                }
                click(occupied, ContainerInput.QUICK_MOVE);
                if (menu.getSlot(occupied).hasItem()) return abort("Your inventory is full.");
            }
            case PickUp -> {
                sourceSlot = findNextSlot(menu);
                if (sourceSlot == -1) {
                    finish();
                    if (closeWhenDone.get()) mc.player.closeContainer();
                    return false;
                }
                click(sourceSlot, ContainerInput.PICKUP);
                step = Step.Place;
            }
            case Place -> {
                click(GrindstoneMenu.INPUT_SLOT, ContainerInput.PICKUP);
                resultDeadline = System.currentTimeMillis() + outputWait.get();
                step = Step.WaitForResult;
            }
            case WaitForResult -> {
                if (!menu.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem()) {
                    if (System.currentTimeMillis() < resultDeadline) return false;

                    failedSlots.add(sourceSlot);
                    if (!menu.getCarried().isEmpty()) click(sourceSlot, ContainerInput.PICKUP);
                    step = Step.ClearInputs;
                    return true;
                }

                click(GrindstoneMenu.RESULT_SLOT, keepSlot.get() ? ContainerInput.PICKUP : ContainerInput.QUICK_MOVE);
                if (menu.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem()) return abort("Your inventory is full.");
                disenchanted++;
                step = keepSlot.get() ? Step.PutBack : Step.ClearInputs;
            }
            case PutBack -> {
                click(sourceSlot, ContainerInput.PICKUP);
                step = Step.ClearInputs;
            }
        }
        return true;
    }

    private boolean abort(String reason) {
        warning(reason);
        finish();
        return false;
    }

    private void click(int slot, ContainerInput input) {
        mc.gameMode.handleContainerInput(lastScreen.getMenu().containerId, slot, 0, input, mc.player);
        nextClick = System.currentTimeMillis() + clickDelay.get();
    }

    private int findNextSlot(GrindstoneMenu menu) {
        int end = menu.slots.size() - (includeHotbar.get() ? 0 : HOTBAR_SIZE);
        for (int i = PLAYER_SLOTS_START; i < end; i++) {
            if (!failedSlots.contains(i) && shouldDisenchant(menu.getSlot(i).getItem())) return i;
        }
        return -1;
    }

    private boolean shouldDisenchant(ItemStack stack) {
        // The grindstone doesn't take stacks.
        if (stack.getCount() != 1 || ignoredItems.get().contains(stack.getItem())) return false;
        if (skipNamed.get() && stack.has(DataComponents.CUSTOM_NAME)) return false;

        return EnchantmentHelper.getEnchantmentsForCrafting(stack).keySet().stream().anyMatch(enchantment -> !enchantment.is(EnchantmentTags.CURSE));
    }
}
