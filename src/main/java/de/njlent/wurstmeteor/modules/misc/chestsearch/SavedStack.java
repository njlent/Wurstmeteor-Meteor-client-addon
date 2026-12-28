package de.njlent.wurstmeteor.modules.misc.chestsearch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.DynamicOps;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * An item stack in a saved container. It stays in its serialized form until somebody looks at it, so that items the
 * game can't read (e.g. from a server with other enchantments) are kept as they are.
 */
public final class SavedStack {
    private final int slot;
    private final int count;
    private final JsonElement item;

    private transient ItemStack stack;
    private transient ItemKey key;
    private transient String text;
    private transient List<SavedStack> contents;

    private SavedStack(int slot, int count, JsonElement item) {
        this.slot = slot;
        this.count = count;
        this.item = item;
    }

    static SavedStack of(int slot, ItemStack stack, DynamicOps<JsonElement> ops) {
        JsonElement item = ItemStack.CODEC.encodeStart(ops, stack.copyWithCount(1)).result().orElseGet(() -> {
            JsonObject onlyId = new JsonObject();
            onlyId.addProperty("id", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            return onlyId;
        });
        SavedStack saved = new SavedStack(slot, stack.getCount(), item);
        saved.stack = stack.copy();
        return saved;
    }

    private static SavedStack inside(ItemStack stack) {
        SavedStack saved = new SavedStack(-1, stack.getCount(), null);
        saved.stack = stack;
        return saved;
    }

    boolean isValid() {
        return slot >= 0 && count > 0 && item != null;
    }

    /** The position among the slots of the container. */
    public int slot() {
        return slot;
    }

    public int count() {
        return count;
    }

    public ItemStack stack() {
        if (stack == null) {
            stack = ItemStack.CODEC.parse(ContainerStorage.get().ops(), item).result().map(parsed -> parsed.copyWithCount(count)).orElseGet(() -> {
                ItemStack unknown = new ItemStack(Items.BARRIER, count);
                unknown.set(DataComponents.CUSTOM_NAME, Component.literal("Unknown item " + item));
                return unknown;
            });
        }
        return stack;
    }

    /** Equal for all stacks that count as the same item. */
    public ItemKey key() {
        if (key == null) key = new ItemKey(stack());
        return key;
    }

    /** The items inside a shulker box or a bundle. */
    public List<SavedStack> contents() {
        if (contents == null) {
            Stream<ItemStack> items = Stream.concat(
                stack().getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItemCopyStream(),
                stack().getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY).itemCopies()
            );
            contents = items.map(SavedStack::inside).toList();
        }
        return contents;
    }

    /** Everything the search can find, without the contents. */
    String text() {
        if (text == null) text = SearchQuery.normalize(String.join("\n", describe(stack())));
        return text;
    }

    /** The serialized components, for searches with "nbt:". */
    String data() {
        return item == null ? "" : SearchQuery.normalize(item.toString());
    }

    private static List<String> describe(ItemStack stack) {
        List<String> lines = new ArrayList<>();
        lines.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        lines.add(stack.getHoverName().getString());
        lines.add(stack.getItemName().getString());

        for (Object2IntMap.Entry<Holder<Enchantment>> entry : EnchantmentHelper.getEnchantmentsForCrafting(stack).entrySet()) {
            Holder<Enchantment> enchantment = entry.getKey();
            lines.add(Enchantment.getFullname(enchantment, entry.getIntValue()).getString());
            lines.add(enchantment.value().description().getString() + " " + entry.getIntValue());
            lines.add(enchantment.getRegisteredName() + " " + entry.getIntValue());
        }

        for (MobEffectInstance effect : stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()) {
            lines.add(PotionContents.getPotionDescription(effect.getEffect(), effect.getAmplifier()).getString());
            lines.add(effect.getEffect().getRegisteredName() + " " + (effect.getAmplifier() + 1));
        }

        for (Component line : stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines()) lines.add(line.getString());
        return lines;
    }
}
