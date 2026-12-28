package de.njlent.wurstmeteor.modules.misc.chestsearch;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import de.njlent.wurstmeteor.modules.misc.ChestSearchModule;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** The search through all recorded containers. */
public final class ChestSearchScreen extends Screen {
    private static final int MAX_WIDTH = 560;
    private static final int MAX_HEIGHT = 340;
    private static final int MARGIN = 6;
    private static final int PADDING = 4;
    private static final int GAP = 3;
    /** The details of a double chest need this much space. */
    private static final int MIN_HEIGHT = 236;
    private static final int MIN_WIDTH = 316;
    private static final int FIELD_HEIGHT = 16;
    private static final int CHIP_HEIGHT = 13;
    private static final int ROW_HEIGHT = 24;
    private static final int SLOT_SIZE = 18;
    private static final int DETAIL_WIDTH = 178;
    private static final int SCROLLBAR_WIDTH = 4;
    private static final int MIN_ROW_TEXT_WIDTH = 100;
    private static final int MAX_ROW_ICONS = 8;
    private static final long CONFIRM_TIME_MS = 3000;

    private static final int BACKGROUND = 0xF0121419;
    private static final int PANEL = 0xFF1A1D24;
    private static final int HOVER = 0xFF252A34;
    private static final int SELECTED = 0xFF2E3644;
    private static final int BUTTON = 0xFF282D38;
    private static final int BUTTON_HOVER = 0xFF364052;
    private static final int BORDER = 0xFF343A47;
    private static final int ACCENT = 0xFF7EC8FF;
    private static final int TEXT = 0xFFE8EAEE;
    private static final int MUTED = 0xFF8F97A6;
    private static final int DISABLED = 0xFF565D6B;
    private static final int GREEN = 0xFF6FD08C;
    private static final int YELLOW = 0xFFE5C167;
    private static final int RED = 0xFFE87272;
    private static final int DIMMED = 0xB01A1D24;

    private enum View {
        Containers,
        Items
    }

    private enum ContainerSort {
        Nearest,
        Newest,
        Fullest,
        Name
    }

    private enum ItemSort {
        Count,
        Name
    }

    /** A container in the list. If there's a search, the groups and slots are only the matching ones. */
    private record Row(SavedContainer container, List<ItemGroup> groups, Set<Integer> matches) {
    }

    private static final class ItemGroup {
        final ItemKey key;
        long count;
        int containers;

        ItemGroup(ItemKey key) {
            this.key = key;
        }
    }

    /** Something that can be clicked. */
    private record Region(int x, int y, int width, int height, IntConsumer action) {
        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
        }
    }

    // The screen opens the way it was left.
    private static ContainerStorage lastStorage;
    private static String query = "";
    private static View view = View.Containers;
    private static ContainerSort containerSort = ContainerSort.Nearest;
    private static ItemSort itemSort = ItemSort.Count;
    /** The filters, null for all. */
    private static String dimension;
    private static SavedContainer.Kind kind;
    private static ItemKey item;
    private static SavedContainer selected;

    private final ChestSearchModule module;
    private EditBox searchBox;
    private EditBox nameBox;
    private EditBox noteBox;
    /** The container that the name and note boxes belong to. */
    private SavedContainer edited;

    private List<Row> rows = List.of();
    private List<ItemGroup> groups = List.of();
    private List<String> dimensions = List.of();
    private int totalContainers;
    private int hiddenRows;
    private long totalItems;
    private int seenVersion = -1;
    private boolean outdated = true;

    private final List<Region> regions = new ArrayList<>();
    private GuiGraphicsExtractor graphics;
    private float scale = 1;
    private double mouseX;
    private double mouseY;
    private MouseButtonEvent click;
    private boolean doubleClick;
    private List<Component> tooltip;
    private ItemStack tooltipStack;
    private int clipTop = Integer.MIN_VALUE;
    private int clipBottom = Integer.MAX_VALUE;

    private double scroll;
    private int scrollTop;
    private int scrollHeight;
    private int contentHeight;
    private boolean draggingScrollbar;
    private SavedContainer deleting;
    private long deletingUntil;
    private long copiedUntil;

    /** @param search the text to search for, empty to keep the last one */
    public ChestSearchScreen(ChestSearchModule module, String search) {
        super(Component.literal("Chest Search"));
        this.module = module;
        if (!search.isBlank()) {
            query = search.trim();
            item = null;
        }
    }

    @Override
    protected void init() {
        searchBox = addBox(100, value -> {
            if (value.equals(query)) return;
            query = value;
            if (!value.isBlank()) item = null;
            filterChanged();
        });
        searchBox.setValue(query);
        nameBox = addBox(50, value -> edit(container -> container.name = value.isBlank() ? null : value.trim()));
        noteBox = addBox(200, value -> edit(container -> container.note = value.isBlank() ? null : value.trim()));
        edited = null;
        setInitialFocus(searchBox);
    }

    private EditBox addBox(int maxLength, java.util.function.Consumer<String> onChange) {
        EditBox box = new EditBox(font, 0, 0, 100, 10, Component.empty());
        box.setMaxLength(maxLength);
        box.setBordered(false);
        box.setTextColor(TEXT);
        box.setResponder(onChange);
        return addWidget(box);
    }

    private void edit(java.util.function.Consumer<SavedContainer> change) {
        // Null while the boxes are being filled.
        if (edited == null) return;
        change.accept(edited);
        ContainerStorage.get().changed();
    }

    @Override
    public void removed() {
        ContainerStorage.flush();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // Data

    private void filterChanged() {
        outdated = true;
        scroll = 0;
    }

    private boolean hasFilter() {
        return item != null || !query.isBlank();
    }

    private void refresh() {
        ContainerStorage storage = ContainerStorage.get();
        if (storage != lastStorage) {
            lastStorage = storage;
            dimension = null;
            item = null;
            selected = null;
            outdated = true;
        }
        if (!outdated && storage.version() == seenVersion) return;
        outdated = false;
        seenVersion = storage.version();

        SearchQuery search = SearchQuery.parse(query);
        boolean filtered = item != null || !search.isEmpty();
        Set<String> foundDimensions = new LinkedHashSet<>();
        Map<ItemKey, ItemGroup> allGroups = new HashMap<>();
        rows = new ArrayList<>();
        totalContainers = storage.containers().size();
        totalItems = 0;

        for (SavedContainer container : storage.containers()) {
            foundDimensions.add(container.dimension);
            if (dimension != null && !dimension.equals(container.dimension) || kind != null && kind != container.kind() || !isInRadius(container)) continue;

            String text = container.text();
            Predicate<SavedStack> filter = item != null ? stack -> stack.key().equals(item) : stack -> search.matches(stack, text);
            Map<ItemKey, ItemGroup> found = new HashMap<>();
            Set<Integer> matches = new HashSet<>();
            for (SavedStack stack : container.items) {
                if (collect(stack, 1, filter, found)) matches.add(stack.slot());
            }

            if (filtered && found.isEmpty()) {
                if (item != null || !search.matches(container)) continue;
                // Found by its name, so everything in it is a result.
                container.items.forEach(stack -> collect(stack, 1, any -> true, found));
            }
            for (ItemGroup group : found.values()) {
                ItemGroup total = allGroups.computeIfAbsent(group.key, ItemGroup::new);
                total.count += group.count;
                total.containers++;
                totalItems += group.count;
            }

            List<ItemGroup> sorted = new ArrayList<>(found.values());
            sorted.sort(Comparator.comparingLong((ItemGroup group) -> -group.count));
            rows.add(new Row(container, sorted, filtered ? matches : Set.of()));
        }

        rows.sort(switch (containerSort) {
            case Nearest -> Comparator.comparingDouble(row -> distance(row.container));
            case Newest -> Comparator.comparingLong(row -> -row.container.lastSeen);
            case Fullest -> Comparator.comparingLong(row -> -row.groups.stream().mapToLong(group -> group.count).sum());
            case Name -> Comparator.comparing(row -> row.container.displayName().toLowerCase(Locale.ROOT));
        });
        hiddenRows = filtered ? 0 : Math.max(0, rows.size() - module.getMaxResults());
        if (hiddenRows > 0) rows = rows.subList(0, module.getMaxResults());

        groups = new ArrayList<>(allGroups.values());
        Comparator<ItemGroup> byName = Comparator.comparing(group -> group.key.icon().getHoverName().getString().toLowerCase(Locale.ROOT));
        groups.sort(itemSort == ItemSort.Name ? byName : Comparator.comparingLong((ItemGroup group) -> -group.count).thenComparing(byName));

        dimensions = foundDimensions.stream().sorted().toList();
        if (selectedRow() < 0) selected = rows.isEmpty() ? null : rows.getFirst().container;
    }

    /** Adds a stack and its contents to the groups if they match. */
    private boolean collect(SavedStack stack, int times, Predicate<SavedStack> filter, Map<ItemKey, ItemGroup> found) {
        boolean matches = filter.test(stack);
        if (matches) found.computeIfAbsent(stack.key(), ItemGroup::new).count += (long) stack.count() * times;
        if (module.searchesContents()) {
            for (SavedStack inner : stack.contents()) matches |= collect(inner, stack.count() * times, filter, found);
        }
        return matches;
    }

    private boolean isInRadius(SavedContainer container) {
        return module.getDisplayRadius() == 0 || distance(container) <= module.getDisplayRadius();
    }

    /** Infinite for containers in other dimensions. */
    private double distance(SavedContainer container) {
        return container.dimension.equals(ContainerStorage.currentDimension()) ? container.center().distanceTo(minecraft.player.position()) : Double.POSITIVE_INFINITY;
    }

    private String place(SavedContainer container) {
        BlockPos pos = container.pos;
        double distance = distance(container);
        return pos.getX() + " " + pos.getY() + " " + pos.getZ() + (distance == Double.POSITIVE_INFINITY ? "" : " (" + Math.round(distance) + " m)");
    }

    private int selectedRow() {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).container == selected) return i;
        }
        return -1;
    }

    // Actions

    private void setView(View newView) {
        view = newView;
        scroll = 0;
    }

    private void showItem(ItemKey key) {
        item = key;
        query = "";
        searchBox.setValue("");
        setView(View.Containers);
        selected = null;
        filterChanged();
    }

    private void select(int row) {
        if (rows.isEmpty()) return;
        row = Math.clamp(row, 0, rows.size() - 1);
        selected = rows.get(row).container;
        int y = row * ROW_HEIGHT;
        scroll = Math.clamp(scroll, y + ROW_HEIGHT - scrollHeight, y);
    }

    private void toggleWaypoint(Row row) {
        module.toggleWaypoint(row.container);
        if (row.container.hasWaypoint()) row.container.selectedSlots().addAll(row.matches);
    }

    private void setHighlighted(Row row, boolean highlighted) {
        module.setHighlighted(row.container, highlighted);
        if (highlighted) row.container.selectedSlots().addAll(row.matches);
    }

    private void clearMarks() {
        for (SavedContainer container : ContainerStorage.get().containers()) {
            container.setWaypoint(false, 0);
            container.setHighlighted(false, 0);
            container.selectedSlots().clear();
        }
        ContainerStorage.get().changed();
    }

    private void delete(SavedContainer container) {
        if (deleting != container || System.currentTimeMillis() > deletingUntil) {
            deleting = container;
            deletingUntil = System.currentTimeMillis() + CONFIRM_TIME_MS;
            return;
        }

        int row = selectedRow();
        deleting = null;
        ContainerStorage.get().remove(container);
        refresh();
        select(row);
    }

    // Rendering

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        extractTransparentBackground(graphics);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        if (minecraft.level == null || minecraft.player == null) return;
        refresh();

        this.graphics = graphics;
        scale = Math.min(module.getTextScale(), Math.min((float) width / MIN_WIDTH, (float) height / MIN_HEIGHT));
        mouseX = graphics.mouseX() / scale;
        mouseY = graphics.mouseY() / scale;
        regions.clear();
        tooltip = null;
        tooltipStack = null;

        graphics.pose().pushMatrix();
        graphics.pose().scale(scale, scale);
        int uiWidth = (int) (width / scale);
        int uiHeight = (int) (height / scale);
        int panelWidth = Math.clamp(uiWidth - MARGIN * 2, MIN_WIDTH, MAX_WIDTH);
        int panelHeight = Math.clamp(uiHeight - MARGIN * 2, MIN_HEIGHT, MAX_HEIGHT);
        int left = (uiWidth - panelWidth) / 2;
        int top = (uiHeight - panelHeight) / 2;
        int right = left + panelWidth;
        int bottom = top + panelHeight;
        graphics.fill(left, top, right, bottom, BACKGROUND);
        graphics.outline(left, top, panelWidth, panelHeight, BORDER);

        int x = left + PADDING;
        int innerWidth = panelWidth - PADDING * 2;
        drawHeader(x, top + PADDING, innerWidth);
        int filterY = top + PADDING + FIELD_HEIGHT + GAP;
        drawFilters(x, filterY);
        int footerY = bottom - PADDING - CHIP_HEIGHT;
        drawFooter(x, footerY, innerWidth);

        int mainY = filterY + CHIP_HEIGHT + GAP;
        int mainHeight = footerY - GAP - mainY;
        if (view == View.Items) drawItems(x, mainY, innerWidth, mainHeight);
        else drawContainers(x, mainY, innerWidth, mainHeight);
        graphics.pose().popMatrix();

        if (tooltip != null && tooltipStack != null) graphics.setTooltipForNextFrame(font, tooltip, tooltipStack.getTooltipImage(), graphics.mouseX(), graphics.mouseY());
        else if (tooltip != null) graphics.setComponentTooltipForNextFrame(font, tooltip, graphics.mouseX(), graphics.mouseY());
    }

    private void drawHeader(int x, int y, int width) {
        int tabX = x + width;
        View[] views = View.values();
        for (int i = views.length - 1; i >= 0; i--) {
            View tab = views[i];
            int tabWidth = font.width(tab.name()) + 12;
            tabX -= tabWidth;
            drawButton(tabX, y, tabWidth, FIELD_HEIGHT, tab.name(), view == tab ? ACCENT : MUTED, view == tab, null, button -> setView(tab));
        }

        int fieldWidth = tabX - 4 - x;
        drawField(searchBox, x, y, fieldWidth, FIELD_HEIGHT, "Search items, enchantments, names...", query.isEmpty() ? 0 : 12);
        if (!query.isEmpty()) {
            int clearX = x + fieldWidth - 13;
            boolean hovered = isHovered(clearX, y, 13, FIELD_HEIGHT);
            graphics.text(font, "x", clearX + 3, y + 4, hovered ? TEXT : MUTED, false);
            addRegion(clearX, y, 13, FIELD_HEIGHT, button -> searchBox.setValue(""));
        } else if (isHovered(x, y, fieldWidth, FIELD_HEIGHT)) {
            tooltip = lines("All words have to match.", "\"in quotes\" keeps words together", "-word excludes something", "nbt:word searches the item data");
        }
    }

    private void drawFilters(int x, int y) {
        x = drawChoice(x, y, dimension == null ? "All dimensions" : dimensionName(dimension), dimension != null, "Dimension", step -> {
            int index = dimension == null ? 0 : dimensions.indexOf(dimension) + 1;
            index = Math.floorMod(index + step, dimensions.size() + 1);
            dimension = index == 0 ? null : dimensions.get(index - 1);
        });
        x = drawChoice(x, y, kind == null ? "All types" : kind.label, kind != null, "Type of container", step -> {
            SavedContainer.Kind[] kinds = SavedContainer.Kind.values();
            int index = Math.floorMod((kind == null ? 0 : kind.ordinal() + 1) + step, kinds.length + 1);
            kind = index == 0 ? null : kinds[index - 1];
        });

        if (view == View.Containers) x = drawChoice(x, y, "Sort: " + containerSort, false, "Order of the list", step -> containerSort = next(ContainerSort.values(), containerSort, step));
        else x = drawChoice(x, y, "Sort: " + itemSort, false, "Order of the items", step -> itemSort = next(ItemSort.values(), itemSort, step));

        if (item != null) {
            String label = trim(item.icon().getHoverName().getString(), 90) + "  x";
            drawButton(x, y, font.width(label) + 8, CHIP_HEIGHT, label, ACCENT, true, "Show everything again", button -> {
                item = null;
                filterChanged();
            });
        }
    }

    private static <T extends Enum<T>> T next(T[] values, T value, int step) {
        return values[Math.floorMod(value.ordinal() + step, values.length)];
    }

    /** Draws a button that goes through several values. */
    private int drawChoice(int x, int y, String label, boolean active, String description, IntConsumer change) {
        int width = font.width(label) + 8;
        drawButton(x, y, width, CHIP_HEIGHT, label, active ? ACCENT : TEXT, active, description + " (left click: next, right click: previous)", button -> {
            change.accept(button == InputConstants.MOUSE_BUTTON_RIGHT ? -1 : 1);
            filterChanged();
        });
        return x + width + 3;
    }

    private void drawFooter(int x, int y, int width) {
        boolean active = module.isActive();
        String status = !active ? "Turned off" : switch (module.getMode()) {
            case Automatic -> "Recording";
            case Manual -> "Manual";
            case Off -> "Paused";
        };
        int color = !active ? RED : module.getMode() == ChestSearchModule.Mode.Automatic ? GREEN : YELLOW;
        int statusWidth = font.width(status) + 17;
        String hint = active ? "Click to turn the module off" : "Nothing is recorded or shown in the world. Click to turn the module on.";
        drawButton(x, y, statusWidth, CHIP_HEIGHT, "", TEXT, false, hint, button -> module.toggle());
        graphics.fill(x + 5, y + 5, x + 9, y + 9, color);
        graphics.text(font, status, x + 13, y + 3, TEXT, false);

        int right = x + width;
        if (ContainerStorage.get().containers().stream().anyMatch(container -> container.hasWaypoint() || container.isHighlighted() || !container.selectedSlots().isEmpty())) {
            right = drawFooterButton(right, y, "Clear marks", "Remove all waypoints and highlights", this::clearMarks);
        }
        if (!rows.isEmpty()) {
            right = drawFooterButton(right, y, "Highlight all", "Highlight all " + rows.size() + " listed containers in the world", () -> rows.forEach(row -> setHighlighted(row, true)));
        }

        String stats;
        if (hiddenRows > 0) stats = rows.size() + " of " + (rows.size() + hiddenRows) + " containers";
        else stats = (rows.size() == totalContainers ? "" : rows.size() + " of ") + totalContainers + (totalContainers == 1 ? " container" : " containers");
        stats += ", " + compact(totalItems) + (totalItems == 1 ? " item" : " items");
        int statsX = x + statusWidth + 6;
        graphics.text(font, trim(stats, right - statsX - 3), statsX, y + 3, MUTED, false);
    }

    private int drawFooterButton(int right, int y, String label, String description, Runnable action) {
        int width = font.width(label) + 8;
        drawButton(right - width, y, width, CHIP_HEIGHT, label, TEXT, false, description, button -> action.run());
        return right - width - 3;
    }

    private void drawContainers(int x, int y, int width, int height) {
        int row = selectedRow();
        int listWidth = row < 0 ? width : width - DETAIL_WIDTH - 4;
        graphics.fill(x, y, x + listWidth, y + height, PANEL);

        if (rows.isEmpty()) {
            drawEmpty(x, y, listWidth, height);
            return;
        }

        beginScroll(x, y, listWidth, height, rows.size() * ROW_HEIGHT);
        int rowWidth = listWidth - (contentHeight > height ? SCROLLBAR_WIDTH + 2 : 0);
        int first = (int) scroll / ROW_HEIGHT;
        for (int i = first; i < rows.size() && i * ROW_HEIGHT < scroll + height; i++) drawRow(i, x, y + i * ROW_HEIGHT - (int) scroll, rowWidth);
        endScroll(x, y, listWidth, height);

        drawDetails(rows.get(row), x + listWidth + 4, y, height);
    }

    private void drawEmpty(int x, int y, int width, int height) {
        List<String> lines;
        if (totalContainers > 0) lines = List.of("Nothing found", hasFilter() ? "Try other words or remove the filters." : "Try other filters.");
        else if (!module.isActive()) lines = List.of("Nothing recorded yet", "Turn the module on below and open a chest.");
        else if (module.getMode() == ChestSearchModule.Mode.Off) lines = List.of("Nothing recorded yet", "Set the mode to Automatic and open a chest.");
        else if (module.getMode() == ChestSearchModule.Mode.Manual) lines = List.of("Nothing recorded yet", "Open a chest and click on Scan.");
        else lines = List.of("Nothing recorded yet", "Open a chest and it shows up here.");

        graphics.centeredText(font, lines.getFirst(), x + width / 2, y + height / 2 - 11, TEXT);
        graphics.centeredText(font, lines.getLast(), x + width / 2, y + height / 2 + 2, MUTED);
    }

    private void drawRow(int index, int x, int y, int width) {
        Row row = rows.get(index);
        SavedContainer container = row.container;
        boolean hovered = isHovered(x, y, width, ROW_HEIGHT);
        if (container == selected || hovered) graphics.fill(x, y, x + width, y + ROW_HEIGHT, container == selected ? SELECTED : HOVER);
        graphics.fill(x, y + 2, x + 2, y + ROW_HEIGHT - 2, dimensionColor(container.dimension));
        graphics.item(container.icon(), x + 5, y + 4);
        if (container.hasWaypoint()) graphics.fill(x + 18, y + 3, x + 22, y + 7, module.getWaypointColor());
        if (container.isHighlighted()) graphics.fill(x + 18, y + 9, x + 22, y + 13, module.getHighlightColor());

        int icons = Math.clamp((width - 24 - MIN_ROW_TEXT_WIDTH) / SLOT_SIZE, 0, MAX_ROW_ICONS);
        int shown = Math.min(icons, row.groups.size());
        int iconX = x + width - 3 - shown * SLOT_SIZE;
        for (int i = 0; i < shown; i++) {
            ItemGroup group = row.groups.get(i);
            graphics.item(group.key.icon(), iconX + i * SLOT_SIZE, y + 4);
            drawCount(group.count, iconX + i * SLOT_SIZE, y + 4);
        }

        int textWidth = iconX - 3 - (x + 25);
        graphics.text(font, trim(container.displayName(), textWidth), x + 25, y + 3, TEXT, false);
        graphics.text(font, trim(place(container), textWidth), x + 25, y + 13, MUTED, false);

        addRegion(x, y, width, ROW_HEIGHT, button -> {
            boolean again = selected == container;
            selected = container;
            if (doubleClick && again) toggleWaypoint(row);
        });
        if (hovered && icons == 0 && !row.groups.isEmpty()) {
            tooltip = row.groups.stream().limit(MAX_ROW_ICONS).<Component>map(group -> Component.literal(group.count + "x ").append(group.key.icon().getHoverName())).toList();
        }
    }

    private void drawDetails(Row row, int x, int y, int height) {
        SavedContainer container = row.container;
        if (edited != container) {
            edited = null;
            nameBox.setValue(container.name == null ? "" : container.name);
            noteBox.setValue(container.note == null ? "" : container.note);
            edited = container;
        }

        graphics.fill(x, y, x + DETAIL_WIDTH, y + height, PANEL);
        int innerX = x + 5;
        int innerWidth = DETAIL_WIDTH - 10;
        drawField(nameBox, innerX, y + 3, innerWidth, CHIP_HEIGHT, container.title != null ? container.title : container.blockName(), 0);

        String place = place(container);
        String world = dimensionName(container.dimension);
        graphics.text(font, place, innerX, y + 19, TEXT, false);
        graphics.text(font, world, innerX + innerWidth - font.width(world), y + 19, dimensionColor(container.dimension), false);
        String contents = container.items.isEmpty() ? "empty" : container.itemCount() + (container.itemCount() == 1 ? " item" : " items");
        graphics.text(font, trim("Seen " + ago(container.lastSeen) + ", " + contents, innerWidth), innerX, y + 29, MUTED, false);

        int columns = container.columns();
        int gridWidth = columns * SLOT_SIZE;
        int gridHeight = Mth.positiveCeilDiv(container.slots, columns) * SLOT_SIZE;
        drawSlots(row, x + (DETAIL_WIDTH - gridWidth) / 2, y + 39, columns);

        int noteY = y + 39 + gridHeight + 2;
        drawField(noteBox, innerX, noteY, innerWidth, CHIP_HEIGHT, "Add a note...", 0);
        drawActions(row, innerX, noteY + CHIP_HEIGHT + 2, innerWidth);
    }

    private void drawActions(Row row, int x, int y, int width) {
        SavedContainer container = row.container;
        boolean waypoint = container.hasWaypoint();
        boolean highlighted = container.isHighlighted();
        boolean confirming = deleting == container && System.currentTimeMillis() < deletingUntil;
        String[] labels = {"Waypoint", "Highlight", System.currentTimeMillis() < copiedUntil ? "OK" : "Copy", confirming ? "Sure?" : "Delete"};
        String[] widest = {"Waypoint", "Highlight", "Copy", "Delete"};
        String[] tooltips = {
            waypoint ? "Remove the waypoint" : "Show the way to this container",
            highlighted ? "Remove the highlight" : "Highlight this container through walls",
            "Copy the coordinates",
            "Forget this container"
        };
        int[] colors = {waypoint ? module.getWaypointColor() : TEXT, highlighted ? module.getHighlightColor() : TEXT, TEXT, confirming ? RED : TEXT};
        IntConsumer[] actions = {
            button -> toggleWaypoint(row),
            button -> setHighlighted(row, !highlighted),
            button -> {
                BlockPos pos = container.pos;
                minecraft.keyboardHandler.setClipboard(pos.getX() + " " + pos.getY() + " " + pos.getZ());
                copiedUntil = System.currentTimeMillis() + 1000;
            },
            button -> delete(container)
        };

        int gap = 3;
        int textWidth = 0;
        for (String label : widest) textWidth += font.width(label);
        int extra = width - gap * (labels.length - 1) - textWidth;
        for (int i = 0; i < labels.length; i++) {
            int buttonWidth = i == labels.length - 1 ? 0 : font.width(widest[i]) + extra / labels.length;
            if (buttonWidth == 0) buttonWidth = width;
            drawButton(x, y, buttonWidth, CHIP_HEIGHT, labels[i], colors[i], i < 2 && colors[i] != TEXT, tooltips[i], actions[i]);
            x += buttonWidth + gap;
            width -= buttonWidth + gap;
        }
    }

    private void drawSlots(Row row, int x, int y, int columns) {
        SavedContainer container = row.container;
        boolean filtered = !row.matches.isEmpty();
        for (int slot = 0; slot < container.slots; slot++) {
            int slotX = x + slot % columns * SLOT_SIZE;
            int slotY = y + slot / columns * SLOT_SIZE;
            graphics.outline(slotX, slotY, SLOT_SIZE, SLOT_SIZE, BORDER);
            if (row.matches.contains(slot)) graphics.fill(slotX + 1, slotY + 1, slotX + SLOT_SIZE - 1, slotY + SLOT_SIZE - 1, module.getMatchColor());
        }

        for (SavedStack stack : container.items) {
            int slotX = x + stack.slot() % columns * SLOT_SIZE;
            int slotY = y + stack.slot() / columns * SLOT_SIZE;
            graphics.item(stack.stack(), slotX + 1, slotY + 1);
            graphics.itemDecorations(font, stack.stack(), slotX + 1, slotY + 1);
            if (filtered && !row.matches.contains(stack.slot())) graphics.fill(slotX + 1, slotY + 1, slotX + SLOT_SIZE - 1, slotY + SLOT_SIZE - 1, DIMMED);

            boolean marked = container.selectedSlots().contains(stack.slot());
            if (marked) graphics.outline(slotX, slotY, SLOT_SIZE, SLOT_SIZE, ACCENT);
            addRegion(slotX, slotY, SLOT_SIZE, SLOT_SIZE, button -> {
                if (button == InputConstants.MOUSE_BUTTON_RIGHT) showItem(stack.key());
                else if (!container.selectedSlots().remove(stack.slot())) container.selectedSlots().add(stack.slot());
            });
            if (!isHovered(slotX, slotY, SLOT_SIZE, SLOT_SIZE)) continue;

            graphics.outline(slotX, slotY, SLOT_SIZE, SLOT_SIZE, TEXT);
            tooltipStack = stack.stack();
            tooltip = new ArrayList<>(getTooltipFromItem(minecraft, stack.stack()));
            tooltip.add(hint(marked ? "Left click: don't mark this slot anymore" : "Left click: mark this slot for the next time you open it"));
            tooltip.add(hint("Right click: find all containers with this item"));
        }
    }

    private void drawItems(int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, PANEL);
        if (groups.isEmpty()) {
            drawEmpty(x, y, width, height);
            return;
        }

        int columns = Math.max(1, (width - SCROLLBAR_WIDTH - 4) / SLOT_SIZE);
        int gridX = x + (width - SCROLLBAR_WIDTH - columns * SLOT_SIZE) / 2;
        beginScroll(x, y, width, height, Mth.positiveCeilDiv(groups.size(), columns) * SLOT_SIZE + 4);
        for (int i = (int) scroll / SLOT_SIZE * columns; i < groups.size(); i++) {
            int slotX = gridX + i % columns * SLOT_SIZE;
            int slotY = y + 2 + i / columns * SLOT_SIZE - (int) scroll;
            if (slotY >= y + height) break;

            ItemGroup group = groups.get(i);
            boolean hovered = isHovered(slotX, slotY, SLOT_SIZE, SLOT_SIZE);
            if (hovered) graphics.fill(slotX, slotY, slotX + SLOT_SIZE, slotY + SLOT_SIZE, SELECTED);
            graphics.item(group.key.icon(), slotX + 1, slotY + 1);
            drawCount(group.count, slotX + 1, slotY + 1);
            addRegion(slotX, slotY, SLOT_SIZE, SLOT_SIZE, button -> showItem(group.key));
            if (!hovered) continue;

            tooltipStack = group.key.icon();
            tooltip = new ArrayList<>(getTooltipFromItem(minecraft, tooltipStack));
            tooltip.add(Component.literal(String.format(Locale.ROOT, "%,d in %d %s", group.count, group.containers, group.containers == 1 ? "container" : "containers")).withStyle(ChatFormatting.AQUA));
            tooltip.add(hint("Click: show the containers"));
        }
        endScroll(x, y, width, height);
    }

    // Widgets

    private void drawButton(int x, int y, int width, int height, String label, int color, boolean lit, String description, IntConsumer action) {
        boolean hovered = isHovered(x, y, width, height);
        graphics.fill(x, y, x + width, y + height, hovered ? BUTTON_HOVER : lit ? SELECTED : BUTTON);
        if (lit) graphics.fill(x, y + height - 1, x + width, y + height, color);
        graphics.text(font, label, x + (width - font.width(label) + 1) / 2, y + (height - 7) / 2, color, false);
        addRegion(x, y, width, height, action);
        if (hovered && description != null) tooltip = lines(description);
    }

    private void drawField(EditBox box, int x, int y, int width, int height, String placeholder, int reserved) {
        boolean focused = getFocused() == box;
        graphics.fill(x, y, x + width, y + height, BUTTON);
        graphics.outline(x, y, width, height, focused ? ACCENT : BORDER);

        int textY = y + (height - 7) / 2;
        box.setX(x + 4);
        box.setY(textY);
        box.setWidth(width - 8 - reserved);
        if (box.getValue().isEmpty()) graphics.text(font, trim(placeholder, width - 14), x + (focused ? 11 : 4), textY, focused ? DISABLED : MUTED, false);
        box.extractRenderState(graphics);

        addRegion(x, y, width, height, button -> {
            setFocused(box);
            setDragging(true);
            box.mouseClicked(click, doubleClick);
        });
    }

    /** Draws an amount like the game does, but in a way that fits into a slot. */
    private void drawCount(long count, int x, int y) {
        if (count == 1) return;
        String text = compact(count);
        float size = font.width(text) > 17 ? 0.7F : 1;
        graphics.pose().pushMatrix();
        graphics.pose().translate(x + 17 - font.width(text) * size, y + 17 - 8 * size);
        graphics.pose().scale(size, size);
        graphics.text(font, text, 0, 0, 0xFFFFFFFF, true);
        graphics.pose().popMatrix();
    }

    private void beginScroll(int x, int y, int width, int height, int contentHeight) {
        this.contentHeight = contentHeight;
        scrollTop = y;
        scrollHeight = height;
        scroll = Math.clamp(scroll, 0, Math.max(0, contentHeight - height));
        clipTop = y;
        clipBottom = y + height;
        graphics.enableScissor(x, y, x + width, y + height);
    }

    private void endScroll(int x, int y, int width, int height) {
        graphics.disableScissor();
        clipTop = Integer.MIN_VALUE;
        clipBottom = Integer.MAX_VALUE;
        if (contentHeight <= height) return;

        int barX = x + width - SCROLLBAR_WIDTH - 1;
        int barY = y + (int) (scroll * (height - barHeight()) / (contentHeight - height));
        boolean active = draggingScrollbar || isHovered(barX - 1, y, SCROLLBAR_WIDTH + 2, height);
        graphics.fill(barX, barY, barX + SCROLLBAR_WIDTH, barY + barHeight(), active ? ACCENT : DISABLED);
        addRegion(barX - 1, y, SCROLLBAR_WIDTH + 2, height, button -> {
            draggingScrollbar = true;
            scrollTo(click.y() / scale);
        });
    }

    private int barHeight() {
        return Math.max(12, scrollHeight * scrollHeight / Math.max(1, contentHeight));
    }

    private void scrollTo(double y) {
        double position = (y - scrollTop - barHeight() / 2.0) / (scrollHeight - barHeight());
        scroll = Math.clamp(position, 0, 1) * Math.max(0, contentHeight - scrollHeight);
    }

    private boolean isHovered(int x, int y, int width, int height) {
        return mouseX >= x && mouseX < x + width && mouseY >= Math.max(y, clipTop) && mouseY < Math.min(y + height, clipBottom);
    }

    private void addRegion(int x, int y, int width, int height, IntConsumer action) {
        int top = Math.max(y, clipTop);
        int bottom = Math.min(y + height, clipBottom);
        if (bottom <= top) return;
        regions.add(new Region(x, top, width, bottom - top, action));
        if (isHovered(x, y, width, height)) graphics.requestCursor(CursorTypes.POINTING_HAND);
    }

    // Input

    private MouseButtonEvent toUi(MouseButtonEvent event) {
        return new MouseButtonEvent(event.x() / scale, event.y() / scale, event.buttonInfo());
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!event.isLeftMouse() && !event.isRightMouse()) return false;
        this.doubleClick = doubleClick;
        for (Region region : regions.reversed()) {
            if (!region.contains(event.x() / scale, event.y() / scale)) continue;
            click = toUi(event);
            // Typing always goes to the search, unless another field was clicked.
            setFocused(searchBox);
            region.action.accept(event.button());
            return true;
        }
        setFocused(searchBox);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (!draggingScrollbar) return super.mouseDragged(toUi(event), dragX / scale, dragY / scale);
        scrollTo(event.y() / scale);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingScrollbar = false;
        return super.mouseReleased(toUi(event));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        scroll -= scrollY * ROW_HEIGHT * 1.5;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        boolean searching = getFocused() == searchBox;
        if (event.isCycleFocus()) {
            if (searching) setView(next(View.values(), view, 1));
            else setFocused(searchBox);
            return true;
        }
        if (event.isConfirmation()) {
            int row = selectedRow();
            if (!searching) setFocused(searchBox);
            else if (view == View.Items && !groups.isEmpty()) showItem(groups.getFirst().key);
            else if (view == View.Containers && row >= 0) toggleWaypoint(rows.get(row));
            return true;
        }
        if (searching && view == View.Containers) {
            int page = Math.max(1, scrollHeight / ROW_HEIGHT - 1);
            int step = event.isUp() ? -1 : event.isDown() ? 1 : event.key() == InputConstants.KEY_PAGEUP ? -page : event.key() == InputConstants.KEY_PAGEDOWN ? page : 0;
            if (step != 0) {
                select(selectedRow() + step);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    // Text

    private String trim(String text, int width) {
        if (font.width(text) <= width) return text;
        return width < 12 ? "" : font.plainSubstrByWidth(text, width - font.width("...")).stripTrailing() + "...";
    }

    private static List<Component> lines(String... lines) {
        return List.of(lines).stream().<Component>map(Component::literal).toList();
    }

    private static Component hint(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    private static String compact(long number) {
        if (number < 1000) return Long.toString(number);
        double value = number;
        int unit = -1;
        while (value >= 1000 && unit < 2) {
            value /= 1000;
            unit++;
        }
        // Rounded down, so that there's never more shown than there is.
        String text = value < 10 ? String.format(Locale.ROOT, "%.1f", Math.floor(value * 10) / 10) : Long.toString((long) value);
        return text + "kMB".charAt(unit);
    }

    private static String ago(long time) {
        long minutes = Math.max(0, System.currentTimeMillis() - time) / 60_000;
        if (minutes < 1) return "just now";
        if (minutes < 60) return minutes + " min ago";
        if (minutes < 60 * 24) return minutes / 60 + " h ago";
        long days = minutes / (60 * 24);
        return days + (days == 1 ? " day ago" : " days ago");
    }

    private static String dimensionName(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "End";
            default -> dimension.substring(dimension.indexOf(':') + 1).replace('_', ' ');
        };
    }

    private static int dimensionColor(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> GREEN;
            case "minecraft:the_nether" -> RED;
            case "minecraft:the_end" -> YELLOW;
            default -> ACCENT;
        };
    }
}
