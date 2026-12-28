package de.njlent.wurstmeteor.modules.misc;

import de.njlent.wurstmeteor.WurstMeteorAddon;
import de.njlent.wurstmeteor.modules.misc.chestsearch.ChestSearchScreen;
import de.njlent.wurstmeteor.modules.misc.chestsearch.ContainerMarkers;
import de.njlent.wurstmeteor.modules.misc.chestsearch.ContainerPreview;
import de.njlent.wurstmeteor.modules.misc.chestsearch.ContainerRecorder;
import de.njlent.wurstmeteor.modules.misc.chestsearch.ContainerStorage;
import de.njlent.wurstmeteor.modules.misc.chestsearch.SavedContainer;
import de.njlent.wurstmeteor.modules.misc.chestsearch.SeedMapperLoot;
import meteordevelopment.meteorclient.events.entity.player.InteractBlockEvent;
import meteordevelopment.meteorclient.events.entity.player.InteractEntityEvent;
import meteordevelopment.meteorclient.events.meteor.MouseClickEvent;
import meteordevelopment.meteorclient.events.packets.InventoryEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WHorizontalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StorageBlockListSetting;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.StorageESP;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.misc.input.KeyAction;
import meteordevelopment.meteorclient.utils.network.MeteorExecutor;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import meteordevelopment.orbit.EventPriority;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.BlockEntityTypes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Remembers what's in every container the player opens and makes it searchable. */
public class ChestSearchModule extends Module {
    private static final int SCAN_BUTTON_WIDTH = 40;
    private static final int SCAN_BUTTON_HEIGHT = 14;
    private static final int CLEANER_INTERVAL_TICKS = 100;

    public enum Mode {
        Automatic,
        Manual,
        Off
    }

    public enum OpenedMarker {
        Line,
        Recolor
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgScreen = settings.createGroup("Screen");
    private final SettingGroup sgWaypoints = settings.createGroup("Waypoints and Highlights");
    private final SettingGroup sgSlots = settings.createGroup("Slot Highlight");
    private final SettingGroup sgOpened = settings.createGroup("Opened Containers");
    private final SettingGroup sgPreview = settings.createGroup("Preview");
    private final SettingGroup sgCleaner = settings.createGroup("Cleaner");
    private final SettingGroup sgLoot = settings.createGroup("Loot Comparison");

    // General

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Automatic records every container you open, Manual adds a Scan button to them and Off records nothing.")
        .defaultValue(Mode.Automatic)
        .build()
    );

    private final Setting<Keybind> openKey = sgGeneral.add(new KeybindSetting.Builder()
        .name("open-key")
        .description("Opens the search. You can also use the .chest-search command.")
        .defaultValue(Keybind.none())
        .action(() -> {
            if (mc.gui.screen() == null && mc.level != null) openScreen("");
        })
        .build()
    );

    private final Setting<List<BlockEntityType<?>>> containers = sgGeneral.add(new StorageBlockListSetting.Builder()
        .name("containers")
        .description("Which containers to record. Blocks without an inventory screen are ignored.")
        .defaultValue(
            BlockEntityTypes.CHEST, BlockEntityTypes.TRAPPED_CHEST, BlockEntityTypes.BARREL, BlockEntityTypes.SHULKER_BOX,
            BlockEntityTypes.ENDER_CHEST, BlockEntityTypes.DISPENSER, BlockEntityTypes.DROPPER, BlockEntityTypes.HOPPER
        )
        .build()
    );

    private final Setting<Boolean> keepEmpty = sgGeneral.add(new BoolSetting.Builder()
        .name("keep-empty")
        .description("Also keeps empty containers. Otherwise only those with your own name or note are kept.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> chatNotifications = sgGeneral.add(new BoolSetting.Builder()
        .name("chat-notifications")
        .description("Shows a chat message when a container was recorded.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> consoleLogs = sgGeneral.add(new BoolSetting.Builder()
        .name("console-logs")
        .description("Writes every change to the game log.")
        .defaultValue(true)
        .build()
    );

    // Screen

    private final Setting<Boolean> searchContents = sgScreen.add(new BoolSetting.Builder()
        .name("search-contents")
        .description("Also searches and counts the items inside shulker boxes and bundles.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> maxResults = sgScreen.add(new IntSetting.Builder()
        .name("max-results")
        .description("How many containers to list without a search. A search always shows everything it finds.")
        .defaultValue(1000)
        .range(10, 1000)
        .sliderRange(10, 1000)
        .build()
    );

    private final Setting<Integer> displayRadius = sgScreen.add(new IntSetting.Builder()
        .name("display-radius")
        .description("Only lists containers within this distance in blocks. 0 = unlimited.")
        .defaultValue(0)
        .min(0)
        .sliderRange(0, 2000)
        .build()
    );

    private final Setting<Double> textScale = sgScreen.add(new DoubleSetting.Builder()
        .name("text-scale")
        .description("Size of the text and everything else on the search screen. It gets smaller by itself if the window is too small.")
        .defaultValue(1)
        .range(0.5, 1.25)
        .sliderRange(0.5, 1.25)
        .build()
    );

    // Waypoints and Highlights

    private final Setting<Integer> waypointTime = sgWaypoints.add(new IntSetting.Builder()
        .name("waypoint-time")
        .description("How many minutes waypoints last. 0 = until you remove them.")
        .defaultValue(1)
        .min(0)
        .sliderRange(0, 240)
        .build()
    );

    private final Setting<SettingColor> waypointColor = sgWaypoints.add(new ColorSetting.Builder()
        .name("waypoint-color")
        .description("The color of waypoints.")
        .defaultValue(new SettingColor(255, 255, 0))
        .build()
    );

    private final Setting<Boolean> waypointTracers = sgWaypoints.add(new BoolSetting.Builder()
        .name("waypoint-tracers")
        .description("Draws lines to waypoints.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Double> waypointScale = sgWaypoints.add(new DoubleSetting.Builder()
        .name("waypoint-scale")
        .description("Size of the waypoint labels.")
        .defaultValue(1.1)
        .range(0.5, 4)
        .sliderRange(0.5, 3)
        .build()
    );

    private final Setting<Integer> espTime = sgWaypoints.add(new IntSetting.Builder()
        .name("esp-time")
        .description("How many seconds highlights last. 0 = until you remove them.")
        .defaultValue(60)
        .min(0)
        .sliderRange(0, 600)
        .build()
    );

    private final Setting<SettingColor> espFill = sgWaypoints.add(new ColorSetting.Builder()
        .name("esp-fill")
        .description("The fill color of highlighted containers.")
        .defaultValue(new SettingColor(34, 255, 136, 64))
        .build()
    );

    private final Setting<SettingColor> espLine = sgWaypoints.add(new ColorSetting.Builder()
        .name("esp-line")
        .description("The outline color of highlighted containers.")
        .defaultValue(new SettingColor(34, 255, 136, 128))
        .build()
    );

    private final Setting<Boolean> clearOnOpen = sgWaypoints.add(new BoolSetting.Builder()
        .name("clear-on-open")
        .description("Removes the waypoint and highlight of a container when you open it.")
        .defaultValue(true)
        .build()
    );

    // Slot Highlight

    private final Setting<Boolean> slotHighlight = sgSlots.add(new BoolSetting.Builder()
        .name("slot-highlight")
        .description("Shows the slots you selected in the search when you open the container, until you point at them.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> slotHighlightColor = sgSlots.add(new ColorSetting.Builder()
        .name("slot-highlight-color")
        .description("The color of selected slots.")
        .defaultValue(new SettingColor(126, 200, 255, 115))
        .build()
    );

    // Opened Containers

    private final Setting<Boolean> markOpened = sgOpened.add(new BoolSetting.Builder()
        .name("mark-opened-chests")
        .description("Marks all containers that are recorded.")
        .defaultValue(false)
        .build()
    );

    private final Setting<OpenedMarker> openedMarker = sgOpened.add(new EnumSetting.Builder<OpenedMarker>()
        .name("opened-chest-marker")
        .description("Line draws a cross on each side. Recolor changes the color in Meteor's storage-esp, or draws a box if that's off.")
        .defaultValue(OpenedMarker.Line)
        .visible(markOpened::get)
        .build()
    );

    private final Setting<SettingColor> openedColor = sgOpened.add(new ColorSetting.Builder()
        .name("opened-chest-color")
        .description("The color of recorded containers.")
        .defaultValue(new SettingColor(255, 153, 0))
        .visible(markOpened::get)
        .build()
    );

    private final Setting<Boolean> hideOpenedTracers = sgOpened.add(new BoolSetting.Builder()
        .name("hide-opened-chest-tracers")
        .description("Hides the tracers of Meteor's storage-esp to recorded containers.")
        .defaultValue(false)
        .build()
    );

    // Preview

    private final Setting<Boolean> displayOnMouse = sgPreview.add(new BoolSetting.Builder()
        .name("display-on-mouse")
        .description("Shows what's in a recorded container while you look at it.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> fixedPreview = sgPreview.add(new BoolSetting.Builder()
        .name("fixed-preview-position")
        .description("Shows the preview at a fixed place instead of below the crosshair.")
        .defaultValue(false)
        .visible(displayOnMouse::get)
        .build()
    );

    private final Setting<ContainerPreview.Anchor> previewAnchor = sgPreview.add(new EnumSetting.Builder<ContainerPreview.Anchor>()
        .name("preview-anchor")
        .description("Where to show the preview. For Dragged, look at a recorded container, open the chat and drag the preview.")
        .defaultValue(ContainerPreview.Anchor.Dragged)
        .visible(() -> displayOnMouse.get() && fixedPreview.get())
        .build()
    );

    private final Setting<Integer> previewGap = sgPreview.add(new IntSetting.Builder()
        .name("preview-anchor-gap")
        .description("Distance from the edge of the screen or from the hotbar.")
        .defaultValue(8)
        .min(0)
        .sliderRange(0, 240)
        .visible(() -> displayOnMouse.get() && fixedPreview.get() && previewAnchor.get() != ContainerPreview.Anchor.Dragged)
        .build()
    );

    private final Setting<Integer> previewX = sgPreview.add(new IntSetting.Builder()
        .name("preview-x")
        .description("X position of the dragged preview.")
        .defaultValue(0)
        .min(0)
        .sliderRange(0, 3840)
        .visible(() -> displayOnMouse.get() && fixedPreview.get() && previewAnchor.get() == ContainerPreview.Anchor.Dragged)
        .build()
    );

    private final Setting<Integer> previewY = sgPreview.add(new IntSetting.Builder()
        .name("preview-y")
        .description("Y position of the dragged preview.")
        .defaultValue(0)
        .min(0)
        .sliderRange(0, 2160)
        .visible(() -> displayOnMouse.get() && fixedPreview.get() && previewAnchor.get() == ContainerPreview.Anchor.Dragged)
        .build()
    );

    private final Setting<SettingColor> previewBackground = sgPreview.add(new ColorSetting.Builder()
        .name("preview-background")
        .description("The background color of the preview.")
        .defaultValue(new SettingColor(16, 16, 16, 209))
        .visible(displayOnMouse::get)
        .build()
    );

    // Cleaner

    private final Setting<Boolean> autoClean = sgCleaner.add(new BoolSetting.Builder()
        .name("auto-clean")
        .description("Removes containers from the list when they don't exist anymore. Turn this off on servers that hide containers.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> cleanerGrace = sgCleaner.add(new IntSetting.Builder()
        .name("cleaner-grace")
        .description("How many seconds to wait after joining or changing the dimension.")
        .defaultValue(10)
        .min(0)
        .sliderRange(0, 60)
        .visible(autoClean::get)
        .build()
    );

    private final Setting<Integer> cleanerRadius = sgCleaner.add(new IntSetting.Builder()
        .name("cleaner-scan-radius")
        .description("Only checks containers within this distance in blocks.")
        .defaultValue(64)
        .min(8)
        .sliderRange(8, 512)
        .visible(autoClean::get)
        .build()
    );

    // Loot Comparison

    private final Setting<Boolean> lootMismatch = sgLoot.add(new BoolSetting.Builder()
        .name("loot-mismatch-notifications")
        .description("Compares new chests with the loot exported by the SeedMapper mod and tells you if somebody was there before.")
        .defaultValue(false)
        .build()
    );

    private final Setting<String> lootFolder = sgLoot.add(new StringSetting.Builder()
        .name("loot-folder")
        .description("The folder with the exports. Leave it empty to look for seedmapper/loot.")
        .defaultValue("")
        .visible(lootMismatch::get)
        .build()
    );

    private final ContainerRecorder recorder = new ContainerRecorder(this);
    private final ContainerPreview preview = new ContainerPreview(this);
    private final SeedMapperLoot seedMapper = new SeedMapperLoot();
    private ContainerStorage storage;
    private String dimension;
    private int ticksInDimension;
    private Button scanButton;

    public ChestSearchModule() {
        super(WurstMeteorAddon.CATEGORY, "chest-search", "Remembers the contents of containers you open and lets you search them.");
    }

    @Override
    public void onActivate() {
        recorder.reset();
        storage = null;
    }

    @Override
    public void onDeactivate() {
        recorder.reset();
        ContainerStorage.flush();
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WHorizontalList list = theme.horizontalList();
        WButton open = list.add(theme.button("Open Search")).widget();
        open.action = () -> {
            if (mc.level != null) openScreen("");
        };

        WButton clear = list.add(theme.button("Forget All Containers")).widget();
        clear.tooltip = "Deletes all recorded containers of this world or server.";
        clear.action = () -> {
            if (mc.level == null) return;
            if (!clear.getText().equals("Really?")) {
                clear.set("Really?");
                return;
            }
            ContainerStorage.get().clear();
            ContainerStorage.get().save();
            clear.set("Forget All Containers");
        };
        return list;
    }

    public void openScreen(String query) {
        mc.gui.setScreen(new ChestSearchScreen(this, query));
    }

    // Recording

    @EventHandler(priority = EventPriority.LOWEST)
    private void onInteractBlock(InteractBlockEvent event) {
        recorder.onBlockClicked(event.result.getBlockPos());
    }

    @EventHandler
    private void onInteractEntity(InteractEntityEvent event) {
        recorder.forgetClick();
    }

    @EventHandler
    private void onSendPacket(PacketEvent.Send event) {
        if (event.packet instanceof ServerboundChatCommandPacket || event.packet instanceof ServerboundChatCommandSignedPacket) recorder.forgetClick();
    }

    @EventHandler
    private void onInventory(InventoryEvent event) {
        recorder.onContents(event.packet.containerId());
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null) return;
        recorder.tick();

        ContainerStorage currentStorage = ContainerStorage.get();
        String currentDimension = ContainerStorage.currentDimension();
        if (currentStorage != storage || !currentDimension.equals(dimension)) {
            storage = currentStorage;
            dimension = currentDimension;
            ticksInDimension = 0;
        }
        ticksInDimension++;
        if (autoClean.get() && ticksInDimension > cleanerGrace.get() * 20 && ticksInDimension % CLEANER_INTERVAL_TICKS == 0) {
            for (SavedContainer missing : storage.removeMissing(cleanerRadius.get())) log("Removed {}, because it doesn't exist anymore", missing.displayName());
        }
        storage.saveIfDue();
    }

    public boolean isRecorded(BlockEntityType<?> type) {
        return containers.get().contains(type);
    }

    public boolean recordsAutomatically() {
        return mode.get() == Mode.Automatic;
    }

    public Mode getMode() {
        return mode.get();
    }

    public boolean keepsEmpty() {
        return keepEmpty.get();
    }

    public void onOpened(SavedContainer container) {
        if (!clearOnOpen.get() || !container.hasWaypoint() && !container.isHighlighted()) return;
        container.setWaypoint(false, 0);
        container.setHighlighted(false, 0);
        ContainerStorage.get().changed();
    }

    public void onRecorded(SavedContainer container) {
        if (chatNotifications.get()) info("Recorded (highlight)%s(default) at (highlight)%s(default) with %d items.", container.displayName(), container.position().toShortString(), container.itemCount());
    }

    public void log(String message, Object... args) {
        if (consoleLogs.get()) WurstMeteorAddon.LOG.info("[Chest Search] " + message, args);
    }

    /** Compares the contents of a chest that was never opened before with its loot table. */
    public void checkLoot(BlockPos min, BlockPos max, List<ItemStack> stacks) {
        if (!lootMismatch.get()) return;

        Map<String, Integer> actual = new HashMap<>();
        for (ItemStack stack : stacks) {
            if (!stack.isEmpty()) actual.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        List<BlockPos> positions = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) positions.add(pos.immutable());
        String folder = lootFolder.get();
        String server = mc.getCurrentServer() == null ? "" : mc.getCurrentServer().ip;
        String dimension = ContainerStorage.currentDimension();

        MeteorExecutor.execute(() -> {
            try {
                Boolean matches = seedMapper.matches(folder, server, dimension, positions, actual);
                if (matches != null && !matches) mc.execute(() -> warning("The contents of the container at (highlight)%s(default) don't match its loot table.", min.toShortString()));
            } catch (IOException e) {
                WurstMeteorAddon.LOG.error("Could not compare the loot", e);
            }
        });
    }

    // Container screens

    /** Creates the button for recording a container by hand. It's hidden until the contents have arrived. */
    public Button createScanButton(AbstractContainerMenu menu, int right, int top) {
        if (!isActive() || mode.get() != Mode.Manual || menu == mc.player.inventoryMenu) return null;

        scanButton = Button.builder(Component.literal("Scan"), button -> recorder.scan())
            .bounds(right - SCAN_BUTTON_WIDTH, top - SCAN_BUTTON_HEIGHT - 1, SCAN_BUTTON_WIDTH, SCAN_BUTTON_HEIGHT)
            .build();
        scanButton.setVisible(false);
        return scanButton;
    }

    public void renderContainer(GuiGraphicsExtractor graphics, AbstractContainerMenu menu, int left, int top) {
        if (!isActive()) return;
        if (scanButton != null) scanButton.setVisible(recorder.canScan(menu));

        SavedContainer container = recorder.openContainer(menu);
        if (container == null || !slotHighlight.get()) return;

        for (Iterator<Integer> iterator = container.selectedSlots().iterator(); iterator.hasNext(); ) {
            Slot slot = recorder.openSlot(iterator.next());
            if (slot == null) continue;

            int x = left + slot.x;
            int y = top + slot.y;
            graphics.fill(x, y, x + 16, y + 16, slotHighlightColor.get().getPacked());
            if (graphics.mouseX() >= x && graphics.mouseX() < x + 16 && graphics.mouseY() >= y && graphics.mouseY() < y + 16) iterator.remove();
        }
    }

    // Rendering

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        ContainerMarkers.renderHighlights(event, espFill.get(), espLine.get());
        ContainerMarkers.renderWaypoints(event, waypointColor.get(), waypointTracers.get());

        boolean recolored = openedMarker.get() == OpenedMarker.Recolor;
        if (markOpened.get() && !(recolored && Modules.get().isActive(StorageESP.class))) ContainerMarkers.renderOpened(event, openedColor.get(), !recolored);
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (mc.level == null || mc.player == null) return;
        ContainerMarkers.renderWaypointLabels(event, waypointColor.get(), waypointScale.get());
        if (displayOnMouse.get()) preview.render(event.graphics, previewBackground.get());
    }

    @EventHandler
    private void onMouseClick(MouseClickEvent event) {
        if (!displayOnMouse.get() || !event.input.isLeftMouse()) return;
        if (event.action == KeyAction.Press && preview.onMousePressed()) event.cancel();
        else if (event.action == KeyAction.Release) preview.onMouseReleased();
    }

    /** The place of the preview, null if it follows the crosshair. */
    public ContainerPreview.Anchor getPreviewAnchor() {
        return fixedPreview.get() ? previewAnchor.get() : null;
    }

    public int getPreviewGap() {
        return previewGap.get();
    }

    public int getPreviewX() {
        return previewX.get();
    }

    public int getPreviewY() {
        return previewY.get();
    }

    public void setPreviewPosition(int x, int y) {
        previewX.set(x);
        previewY.set(y);
    }

    /** The color that storage-esp should use for a block, null for its own one. */
    public Color getStorageColor(BlockPos pos) {
        return isActive() && markOpened.get() && openedMarker.get() == OpenedMarker.Recolor && isRecorded(pos) ? openedColor.get() : null;
    }

    public boolean hidesTracer(BlockPos pos) {
        return isActive() && hideOpenedTracers.get() && isRecorded(pos);
    }

    private static boolean isRecorded(BlockPos pos) {
        return ContainerStorage.get().at(ContainerStorage.currentDimension(), pos) != null;
    }

    // Settings for the screen

    public boolean searchesContents() {
        return searchContents.get();
    }

    public int getMaxResults() {
        return maxResults.get();
    }

    public int getDisplayRadius() {
        return displayRadius.get();
    }

    public float getTextScale() {
        return textScale.get().floatValue();
    }

    public int getMatchColor() {
        return slotHighlightColor.get().getPacked();
    }

    public int getWaypointColor() {
        return new Color(waypointColor.get()).a(255).getPacked();
    }

    public int getHighlightColor() {
        return new Color(espLine.get()).a(255).getPacked();
    }

    public void toggleWaypoint(SavedContainer container) {
        container.setWaypoint(!container.hasWaypoint(), waypointTime.get() * 60_000L);
        ContainerStorage.get().changed();
    }

    public void setHighlighted(SavedContainer container, boolean highlighted) {
        container.setHighlighted(highlighted, espTime.get() * 1000L);
        ContainerStorage.get().changed();
    }
}
