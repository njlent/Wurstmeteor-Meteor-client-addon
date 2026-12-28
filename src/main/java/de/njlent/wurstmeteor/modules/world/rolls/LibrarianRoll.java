package de.njlent.wurstmeteor.modules.world.rolls;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

/** The two trades of a novice librarian. */
public record LibrarianRoll(Offer first, Offer second) {
    public static final Identifier SEQUENCE = Identifier.withDefaultNamespace("trade_set/librarian/level_1");
    private static final int PAPER_PRICE = 24;
    private static final int BOOKSHELF_PRICE = 9;

    public enum Kind {
        Paper,
        EnchantedBook,
        Bookshelf
    }

    /**
     * @param enchantment the id of the enchantment, null if this is not an enchanted book
     * @param price       the price without any discounts
     */
    public record Offer(Kind kind, String enchantment, int level, int price) {
        private static Offer of(MerchantOffer offer) {
            ItemStack cost = offer.getBaseCostA();
            ItemStack result = offer.getResult();
            if (cost.is(Items.PAPER) && result.is(Items.EMERALD)) return new Offer(Kind.Paper, null, 0, cost.getCount());
            if (result.is(Items.BOOKSHELF)) return new Offer(Kind.Bookshelf, null, 0, cost.getCount());
            if (!result.is(Items.ENCHANTED_BOOK)) return null;

            ItemEnchantments enchantments = EnchantmentHelper.getEnchantmentsForCrafting(result);
            if (enchantments.size() != 1) return null;
            Holder<Enchantment> enchantment = enchantments.keySet().iterator().next();
            return new Offer(Kind.EnchantedBook, enchantment.getRegisteredName(), enchantments.getLevel(enchantment), cost.getCount());
        }

        public boolean isBook(String enchantment, int level) {
            return kind == Kind.EnchantedBook && this.enchantment.equals(enchantment) && (level == 0 || this.level == level);
        }
    }

    private record Tradeable(String id, int minLevel, int maxLevel, boolean doublePrice) {
    }

    /** Returns null if these are not the trades of a normal librarian. */
    public static LibrarianRoll of(List<MerchantOffer> offers) {
        if (offers.size() < 2) return null;

        Offer first = Offer.of(offers.get(0));
        Offer second = Offer.of(offers.get(1));
        return first == null || second == null || first.kind() == second.kind() ? null : new LibrarianRoll(first, second);
    }

    public Stream<Offer> offers() {
        return Stream.of(first, second);
    }

    /** All enchantments that librarians sell, in the order that the server uses. */
    public static List<Holder<Enchantment>> tradeableEnchantments(RegistryAccess registries) {
        return registries.lookupOrThrow(Registries.ENCHANTMENT).get(EnchantmentTags.TRADEABLE).map(HolderSet::stream).orElseGet(Stream::empty).map(holder -> (Holder<Enchantment>) holder).toList();
    }

    /** See AbstractVillager.addOffersFromItemListingsWithoutDuplicates and EnchantRandomlyFunction. */
    static Function<RandomSource, LibrarianRoll> roller(RegistryAccess registries) {
        List<Tradeable> enchantments = tradeableEnchantments(registries).stream().map(holder -> new Tradeable(holder.getRegisteredName(),
            holder.value().getMinLevel(), holder.value().getMaxLevel(), holder.is(EnchantmentTags.DOUBLE_TRADE_PRICE))).toList();

        return random -> {
            List<Kind> kinds = new ArrayList<>(List.of(Kind.values()));
            Offer first = rollOffer(kinds.remove(random.nextInt(kinds.size())), enchantments, random);
            Offer second = rollOffer(kinds.remove(random.nextInt(kinds.size())), enchantments, random);
            return new LibrarianRoll(first, second);
        };
    }

    private static Offer rollOffer(Kind kind, List<Tradeable> enchantments, RandomSource random) {
        if (kind == Kind.Paper) return new Offer(kind, null, 0, PAPER_PRICE);
        if (kind == Kind.Bookshelf) return new Offer(kind, null, 0, BOOKSHELF_PRICE);

        Tradeable enchantment = enchantments.get(random.nextInt(enchantments.size()));
        int level = Mth.nextInt(random, enchantment.minLevel(), enchantment.maxLevel());
        int price = 2 + random.nextInt(5 + level * 10) + 3 * level;
        if (enchantment.doublePrice()) price *= 2;
        return new Offer(kind, enchantment.id(), level, Math.min(price, Items.EMERALD.getDefaultMaxStackSize()));
    }
}
