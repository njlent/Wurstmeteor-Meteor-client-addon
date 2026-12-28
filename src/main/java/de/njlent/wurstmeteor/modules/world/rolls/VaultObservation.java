package de.njlent.wurstmeteor.modules.world.rolls;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.OminousBottleAmplifier;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the player has seen of an opened vault.
 *
 * @param totals how many of each item there were, 0 if unknown
 * @param stacks a description of every single stack, sorted, or null if the player has only entered the totals
 */
public record VaultObservation(Map<String, Integer> totals, List<String> stacks) {
    public static VaultObservation of(List<ItemStack> stacks) {
        return new VaultObservation(count(stacks), stacks.stream().map(VaultObservation::fingerprint).sorted().toList());
    }

    /**
     * Reads a list like <code>emerald=7,diamond</code>. All items of the opening have to be in it, but the counts are optional.
     */
    public static VaultObservation parse(String text) {
        Map<String, Integer> totals = new HashMap<>();
        for (String part : text.split("[,\\s]+")) {
            if (part.isEmpty()) continue;

            int separator = part.indexOf('=');
            Identifier id = Identifier.tryParse(separator == -1 ? part : part.substring(0, separator));
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) throw new IllegalArgumentException("Unknown item: " + part);

            int count = 0;
            if (separator != -1) {
                try {
                    count = Integer.parseInt(part.substring(separator + 1));
                } catch (NumberFormatException e) {
                    count = -1;
                }
                if (count < 1) throw new IllegalArgumentException("Invalid count: " + part);
            }
            totals.merge(id.toString(), count, Integer::sum);
        }
        if (totals.isEmpty()) throw new IllegalArgumentException("There are no items in this list.");
        return new VaultObservation(totals, null);
    }

    public boolean matches(VaultRoll roll) {
        // Comparing the totals first is a lot cheaper, and only few rolls get past it.
        Map<String, Integer> expected = count(roll.stacks());
        if (!expected.keySet().equals(totals.keySet())) return false;
        for (Map.Entry<String, Integer> total : totals.entrySet()) {
            if (total.getValue() != 0 && !total.getValue().equals(expected.get(total.getKey()))) return false;
        }
        return stacks == null || stacks.equals(of(roll.stacks()).stacks());
    }

    private static Map<String, Integer> count(List<ItemStack> stacks) {
        Map<String, Integer> totals = new HashMap<>();
        for (ItemStack stack : stacks) totals.merge(VaultRoll.idOf(stack).toString(), stack.getCount(), Integer::sum);
        return totals;
    }

    private static String fingerprint(ItemStack stack) {
        StringBuilder text = new StringBuilder(VaultRoll.idOf(stack).toString()).append(" x").append(stack.getCount());

        Map<String, Integer> enchantments = new TreeMap<>();
        EnchantmentHelper.getEnchantmentsForCrafting(stack).entrySet().forEach(entry -> enchantments.put(entry.getKey().getRegisteredName(), entry.getIntValue()));
        if (!enchantments.isEmpty()) text.append(' ').append(enchantments);

        PotionContents potion = stack.get(DataComponents.POTION_CONTENTS);
        if (potion != null) text.append(' ').append(potion.potion().map(Holder<Potion>::getRegisteredName).orElse("none"));

        OminousBottleAmplifier amplifier = stack.get(DataComponents.OMINOUS_BOTTLE_AMPLIFIER);
        if (amplifier != null) text.append(' ').append(amplifier.value());
        return text.toString();
    }
}
