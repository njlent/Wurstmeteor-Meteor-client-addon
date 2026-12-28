package de.njlent.wurstmeteor.modules.misc.chestsearch;

import de.njlent.wurstmeteor.modules.misc.ChestSearchModule;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Shows the contents of the container the player is looking at. */
public final class ContainerPreview {
    public enum Anchor {
        Dragged,
        HudLeft,
        HudRight,
        TopLeft,
        TopRight,
        BottomLeft,
        BottomRight
    }

    private static final int SLOT_SIZE = 18;
    private static final int PADDING = 4;
    private static final int CROSSHAIR_GAP = 18;
    private static final int HOTBAR_HALF_WIDTH = 91;
    private static final int BORDER = 0xFF808080;
    private static final int SLOT_BACKGROUND = 0x80303030;
    private static final int SLOT_BORDER = 0xFF555555;

    private final ChestSearchModule module;
    private boolean visible;
    private int x;
    private int y;
    private int width;
    private int height;
    private boolean dragging;
    private double dragX;
    private double dragY;

    public ContainerPreview(ChestSearchModule module) {
        this.module = module;
    }

    public void render(GuiGraphicsExtractor graphics, Color background) {
        SavedContainer container = mc.gui.screen() == null || mc.gui.screen() instanceof ChatScreen ? findTarget() : null;
        visible = container != null;
        if (!visible) {
            dragging = false;
            return;
        }

        int columns = container.columns();
        int rows = Mth.positiveCeilDiv(container.slots, columns);
        width = columns * SLOT_SIZE + PADDING * 2;
        height = rows * SLOT_SIZE + PADDING * 2;
        updatePosition(graphics.guiWidth(), graphics.guiHeight());

        graphics.fill(x, y, x + width, y + height, background.getPacked());
        graphics.outline(x, y, width, height, BORDER);
        for (int slot = 0; slot < container.slots; slot++) {
            int slotX = slotX(slot, columns);
            int slotY = slotY(slot, columns);
            graphics.fill(slotX, slotY, slotX + SLOT_SIZE - 2, slotY + SLOT_SIZE - 2, SLOT_BACKGROUND);
            graphics.outline(slotX - 1, slotY - 1, SLOT_SIZE, SLOT_SIZE, SLOT_BORDER);
        }
        for (SavedStack stack : container.items) {
            graphics.item(stack.stack(), slotX(stack.slot(), columns), slotY(stack.slot(), columns));
            graphics.itemDecorations(mc.font, stack.stack(), slotX(stack.slot(), columns), slotY(stack.slot(), columns));
        }
    }

    private int slotX(int slot, int columns) {
        return x + PADDING + 1 + slot % columns * SLOT_SIZE;
    }

    private int slotY(int slot, int columns) {
        return y + PADDING + 1 + slot / columns * SLOT_SIZE;
    }

    private static SavedContainer findTarget() {
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;

        BlockPos pos = hit.getBlockPos();
        ContainerStorage storage = ContainerStorage.get();
        if (mc.level.getBlockState(pos).getBlock() instanceof EnderChestBlock) return storage.enderChest();
        return storage.at(ContainerStorage.currentDimension(), pos);
    }

    private void updatePosition(int screenWidth, int screenHeight) {
        Anchor anchor = module.getPreviewAnchor();
        int gap = module.getPreviewGap();

        if (dragging) {
            x = (int) Math.round(mouseX() - dragX);
            y = (int) Math.round(mouseY() - dragY);
        } else if (anchor == null || anchor == Anchor.Dragged && module.getPreviewX() == 0 && module.getPreviewY() == 0) {
            x = (screenWidth - width) / 2;
            y = screenHeight / 2 + CROSSHAIR_GAP;
        } else {
            x = switch (anchor) {
                case Dragged -> module.getPreviewX();
                case HudLeft -> screenWidth / 2 - HOTBAR_HALF_WIDTH - gap - width;
                case HudRight -> screenWidth / 2 + HOTBAR_HALF_WIDTH + gap;
                case TopLeft, BottomLeft -> gap;
                case TopRight, BottomRight -> screenWidth - width - gap;
            };
            y = switch (anchor) {
                case Dragged -> module.getPreviewY();
                case HudLeft, HudRight -> screenHeight - height;
                case TopLeft, TopRight -> gap;
                case BottomLeft, BottomRight -> screenHeight - height - gap;
            };
        }

        x = Math.clamp(x, 0, Math.max(0, screenWidth - width));
        y = Math.clamp(y, 0, Math.max(0, screenHeight - height));
    }

    /** Starts dragging the preview, which is possible while the chat is open. */
    public boolean onMousePressed() {
        if (!visible || !(mc.gui.screen() instanceof ChatScreen) || module.getPreviewAnchor() != Anchor.Dragged) return false;
        if (mouseX() < x || mouseY() < y || mouseX() >= x + width || mouseY() >= y + height) return false;

        dragging = true;
        dragX = mouseX() - x;
        dragY = mouseY() - y;
        return true;
    }

    public void onMouseReleased() {
        if (!dragging) return;
        dragging = false;
        module.setPreviewPosition(x, y);
    }

    private static double mouseX() {
        return mc.mouseHandler.getScaledXPos(mc.getWindow());
    }

    private static double mouseY() {
        return mc.mouseHandler.getScaledYPos(mc.getWindow());
    }
}
