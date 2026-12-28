package de.njlent.wurstmeteor.modules.world.rolls;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.OminousBottleAmplifier;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** What a trial chamber vault gives you. Contains the loot tables from data/minecraft/loot_table/chests/trial_chambers. */
public record VaultRoll(List<ItemStack> stacks) {
    private record Entry(Item item, int weight, Function<RandomSource, ItemStack> roller) {
    }

    /** A loot table with a single pool that is rolled once. */
    private record Table(List<Entry> entries, int totalWeight) {
        private static Table of(Entry... entries) {
            return new Table(List.of(entries), Arrays.stream(entries).mapToInt(Entry::weight).sum());
        }

        private ItemStack roll(RandomSource random) {
            int index = random.nextInt(totalWeight);
            for (Entry entry : entries) {
                index -= entry.weight();
                if (index < 0) return entry.roller().apply(random);
            }
            throw new IllegalStateException("The weights don't add up");
        }
    }

    static Identifier sequence(boolean ominous) {
        return Identifier.withDefaultNamespace(ominous ? "chests/trial_chambers/reward_ominous" : "chests/trial_chambers/reward");
    }

    static Function<RandomSource, VaultRoll> roller(boolean ominous, RegistryAccess registries) {
        Tables tables = new Tables(registries.lookupOrThrow(Registries.ENCHANTMENT));
        Table common = ominous ? tables.ominousCommon() : tables.common();
        Table rare = ominous ? tables.ominousRare() : tables.rare();
        Table unique = ominous ? tables.ominousUnique() : tables.unique();
        float uniqueChance = ominous ? 0.75f : 0.25f;

        return random -> {
            List<ItemStack> stacks = new ArrayList<>();
            stacks.add(random.nextInt(10) < 8 ? rare.roll(random) : common.roll(random));
            for (int i = Mth.nextInt(random, 1, 3); i > 0; i--) stacks.add(common.roll(random));
            if (random.nextFloat() < uniqueChance) stacks.add(unique.roll(random));
            return new VaultRoll(stacks);
        };
    }

    /** All items that vaults can contain. */
    public static List<Item> possibleItems(boolean ominous, RegistryAccess registries) {
        Tables tables = new Tables(registries.lookupOrThrow(Registries.ENCHANTMENT));
        List<Table> all = ominous ? List.of(tables.ominousCommon(), tables.ominousRare(), tables.ominousUnique()) : List.of(tables.common(), tables.rare(), tables.unique());
        return all.stream().flatMap(table -> table.entries().stream()).map(Entry::item).distinct().toList();
    }

    public int count(Item item) {
        return stacks.stream().filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    public String describe() {
        return stacks.stream().map(VaultRoll::describe).collect(Collectors.joining(", "));
    }

    public static String describe(ItemStack stack) {
        StringBuilder text = new StringBuilder(stack.getHoverName().getString());
        if (stack.getCount() > 1) text.append(" x").append(stack.getCount());

        OminousBottleAmplifier amplifier = stack.get(DataComponents.OMINOUS_BOTTLE_AMPLIFIER);
        if (amplifier != null) text.append(' ').append(amplifier.value() + 1);

        ItemEnchantments enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack);
        if (!enchantments.isEmpty()) {
            text.append(enchantments.entrySet().stream().map(entry -> Enchantment.getFullname(entry.getKey(), entry.getIntValue()).getString()).collect(Collectors.joining(", ", " (", ")")));
        }
        return text.toString();
    }

    private record Tables(Registry<Enchantment> enchantments) {
        private Table common() {
            return Table.of(
                item(4, Items.ARROW, 2, 8),
                arrow(4, Potions.POISON, 2, 8),
                item(4, Items.EMERALD, 2, 4),
                item(3, Items.WIND_CHARGE, 1, 3),
                item(3, Items.IRON_INGOT, 1, 4),
                item(3, Items.HONEY_BOTTLE, 1, 2),
                ominousBottle(2, 0, 1),
                item(1, Items.WIND_CHARGE, 4, 12),
                item(1, Items.DIAMOND, 1, 2)
            );
        }

        private Table rare() {
            return Table.of(
                item(3, Items.EMERALD, 2, 4),
                damaged(3, Items.SHIELD, 0.5f, 1),
                enchanted(3, Items.BOW, 5, 15),
                enchanted(2, Items.CROSSBOW, 5, 20),
                enchanted(2, Items.IRON_AXE, 0, 10),
                enchanted(2, Items.IRON_CHESTPLATE, 0, 10),
                item(2, Items.GOLDEN_CARROT, 1, 2),
                book(2, Enchantments.SHARPNESS, Enchantments.BANE_OF_ARTHROPODS, Enchantments.EFFICIENCY, Enchantments.FORTUNE, Enchantments.SILK_TOUCH, Enchantments.FEATHER_FALLING),
                book(2, Enchantments.RIPTIDE, Enchantments.LOYALTY, Enchantments.CHANNELING, Enchantments.IMPALING, Enchantments.MENDING),
                enchanted(1, Items.DIAMOND_CHESTPLATE, 5, 15),
                enchanted(1, Items.DIAMOND_AXE, 5, 15)
            );
        }

        private Table unique() {
            return Table.of(
                item(4, Items.GOLDEN_APPLE),
                item(3, Items.BOLT_ARMOR_TRIM_SMITHING_TEMPLATE),
                item(2, Items.GUSTER_BANNER_PATTERN),
                item(2, Items.MUSIC_DISC_PRECIPICE),
                item(1, Items.TRIDENT)
            );
        }

        private Table ominousCommon() {
            return Table.of(
                item(5, Items.EMERALD, 4, 10),
                item(4, Items.WIND_CHARGE, 8, 12),
                arrow(3, Potions.STRONG_SLOWNESS, 4, 12),
                item(2, Items.DIAMOND, 2, 3),
                ominousBottle(1, 2, 4)
            );
        }

        private Table ominousRare() {
            return Table.of(
                item(5, Items.EMERALD_BLOCK),
                item(4, Items.IRON_BLOCK),
                enchanted(4, Items.CROSSBOW, 5, 20),
                item(3, Items.GOLDEN_APPLE),
                enchanted(3, Items.DIAMOND_AXE, 10, 20),
                enchanted(3, Items.DIAMOND_CHESTPLATE, 10, 20),
                book(2, Enchantments.KNOCKBACK, Enchantments.PUNCH, Enchantments.SMITE, Enchantments.LOOTING, Enchantments.MULTISHOT),
                book(2, Enchantments.BREACH, Enchantments.DENSITY),
                new Entry(Items.ENCHANTED_BOOK, 2, random -> enchantedBook(enchantments.getOrThrow(Enchantments.WIND_BURST), 1)),
                item(1, Items.DIAMOND_BLOCK)
            );
        }

        private Table ominousUnique() {
            return Table.of(
                item(3, Items.ENCHANTED_GOLDEN_APPLE),
                item(3, Items.FLOW_ARMOR_TRIM_SMITHING_TEMPLATE),
                item(2, Items.FLOW_BANNER_PATTERN),
                item(1, Items.MUSIC_DISC_CREATOR),
                item(1, Items.HEAVY_CORE)
            );
        }

        private static Entry item(int weight, Item item) {
            return new Entry(item, weight, random -> new ItemStack(item));
        }

        private static Entry item(int weight, Item item, int min, int max) {
            return new Entry(item, weight, random -> new ItemStack(item, Mth.nextInt(random, min, max)));
        }

        private static Entry arrow(int weight, Holder<Potion> potion, int min, int max) {
            return new Entry(Items.TIPPED_ARROW, weight, random -> {
                ItemStack stack = PotionContents.createItemStack(Items.TIPPED_ARROW, potion);
                stack.setCount(Mth.nextInt(random, min, max));
                return stack;
            });
        }

        private static Entry ominousBottle(int weight, int min, int max) {
            return new Entry(Items.OMINOUS_BOTTLE, weight, random -> {
                ItemStack stack = new ItemStack(Items.OMINOUS_BOTTLE);
                stack.set(DataComponents.OMINOUS_BOTTLE_AMPLIFIER, new OminousBottleAmplifier(Mth.nextInt(random, min, max)));
                return stack;
            });
        }

        private static Entry damaged(int weight, Item item, float min, float max) {
            return new Entry(item, weight, random -> {
                ItemStack stack = new ItemStack(item);
                stack.setDamageValue(Mth.floor((1 - Mth.nextFloat(random, min, max)) * stack.getMaxDamage()));
                return stack;
            });
        }

        /** See EnchantWithLevelsFunction. */
        private Entry enchanted(int weight, Item item, int minLevels, int maxLevels) {
            HolderSet<Enchantment> options = enchantments.getOrThrow(EnchantmentTags.ON_RANDOM_LOOT);
            return new Entry(item, weight, random -> EnchantmentHelper.enchantItem(random, new ItemStack(item), Mth.nextInt(random, minLevels, maxLevels), options.stream()));
        }

        /** See EnchantRandomlyFunction. */
        @SafeVarargs
        private Entry book(int weight, ResourceKey<Enchantment>... options) {
            return new Entry(Items.ENCHANTED_BOOK, weight, random -> {
                Holder<Enchantment> enchantment = enchantments.getOrThrow(options[random.nextInt(options.length)]);
                return enchantedBook(enchantment, Mth.nextInt(random, enchantment.value().getMinLevel(), enchantment.value().getMaxLevel()));
            });
        }

        private static ItemStack enchantedBook(Holder<Enchantment> enchantment, int level) {
            ItemStack stack = new ItemStack(Items.ENCHANTED_BOOK);
            stack.enchant(enchantment, level);
            return stack;
        }
    }

    static Identifier idOf(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem());
    }
}
