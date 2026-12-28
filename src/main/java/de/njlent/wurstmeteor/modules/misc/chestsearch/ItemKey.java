package de.njlent.wurstmeteor.modules.misc.chestsearch;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;

/** Groups stacks by item and components. Damage and the contents of shulker boxes and bundles don't matter. */
public final class ItemKey {
    private final ItemStack stack;
    private final int hash;

    ItemKey(ItemStack source) {
        stack = source.copyWithCount(1);
        if (stack.isDamageableItem()) stack.setDamageValue(0);
        stack.remove(DataComponents.REPAIR_COST);
        stack.remove(DataComponents.CONTAINER);
        stack.remove(DataComponents.BUNDLE_CONTENTS);
        hash = ItemStack.hashItemAndComponents(stack);
    }

    /** The item for display, always a single one. */
    public ItemStack icon() {
        return stack;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ItemKey key && key.hash == hash && ItemStack.isSameItemSameComponents(stack, key.stack);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
