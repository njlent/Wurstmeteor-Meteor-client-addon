package de.njlent.wurstmeteor.modules.world;

import de.njlent.wurstmeteor.modules.world.rolls.LibrarianRoll;
import de.njlent.wurstmeteor.modules.world.rolls.RollModule;
import de.njlent.wurstmeteor.modules.world.rolls.RollSequence;
import de.njlent.wurstmeteor.modules.world.rolls.RollTracker;
import de.njlent.wurstmeteor.util.WorldRender;
import meteordevelopment.meteorclient.events.entity.player.InteractEntityEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Predicts the first two trades of librarians. The server uses the same random sequence for all of them. */
public class VillagerRollModule extends RollModule {
    private static final int MAX_LISTED_BOOKS = 200;
    private static final Color TITLE_COLOR = new Color(85, 255, 255);
    private static final Color TARGET_COLOR = new Color(255, 220, 80);

    private final Setting<Integer> shownRolls = sgDisplay.add(new IntSetting.Builder()
        .name("shown-rolls")
        .description("How many future rolls are shown above librarians.")
        .defaultValue(1)
        .range(1, 10)
        .sliderRange(1, 10)
        .visible(this::isEspEnabled)
        .build()
    );

    private final Map<UUID, LibrarianRoll> seenRolls = new HashMap<>();
    private RollTracker<LibrarianRoll, LibrarianRoll> tracker;
    private UUID lastVillager;

    public VillagerRollModule() {
        super("villager-roll", "Predicts which books librarians will sell when you replace their lectern. Needs the world seed.");
    }

    @Override
    protected List<RollTracker<?, ?>> createTrackers(RegistryAccess registries) {
        seenRolls.clear();
        lastVillager = null;
        tracker = createLibrarianTracker(registries);
        return List.of(tracker);
    }

    // Trades

    @EventHandler
    private void onInteractEntity(InteractEntityEvent event) {
        if (event.entity instanceof Villager villager) lastVillager = villager.getUUID();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (!isLoaded() || mc.level == null || mc.player == null) return;

        // As soon as a villager loses its job, its next trades will be new ones, even if they look the same.
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (entity instanceof Villager villager && !isLibrarian(villager)) seenRolls.remove(villager.getUUID());
        }

        if (!(mc.player.containerMenu instanceof MerchantMenu menu) || menu.getOffers().size() < 2 || menu.getTraderLevel() > 1 || lastVillager == null) return;
        if (!(mc.level.getEntity(lastVillager) instanceof Villager villager) || !isNoviceLibrarian(villager)) return;

        LibrarianRoll roll = LibrarianRoll.of(menu.getOffers());
        if (roll != null && !roll.equals(seenRolls.put(lastVillager, roll))) tracker.observe(roll);
    }

    private static boolean isLibrarian(Villager villager) {
        return villager.getVillagerData().profession().is(VillagerProfession.LIBRARIAN);
    }

    private static boolean isNoviceLibrarian(Villager villager) {
        return isLibrarian(villager) && villager.getVillagerData().level() == 1;
    }

    // Display

    @EventHandler
    private void onRender(Render2DEvent event) {
        if (!isEspEnabled() || !isLoaded() || !tracker.sequence().isKnown()) return;

        List<WorldRender.Line> lines = null;
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof Villager villager) || !isNoviceLibrarian(villager) || !isInRange(villager.position())) continue;

            if (lines == null) lines = createLabel();
            Vec3 pos = villager.getPosition(event.tickDelta).add(0, villager.getBbHeight() + 0.65, 0);
            WorldRender.label(event, pos, labelScale(), lines);
        }
    }

    private List<WorldRender.Line> createLabel() {
        RollSequence<LibrarianRoll, LibrarianRoll> sequence = tracker.sequence();
        List<WorldRender.Line> lines = new ArrayList<>();
        lines.add(new WorldRender.Line("Librarian prediction", TITLE_COLOR));
        if (sequence.current() != null) addToLabel(lines, "Current", sequence.current());
        for (int i = 0; i < shownRolls.get(); i++) addToLabel(lines, i == 0 ? "Next" : "+" + (i + 1), sequence.peek(i));
        return lines;
    }

    private void addToLabel(List<WorldRender.Line> lines, String title, LibrarianRoll roll) {
        Color color = tracker.matchesTarget(roll) ? TARGET_COLOR : Color.WHITE;
        lines.add(new WorldRender.Line(title + " 1: " + describe(roll.first()), color));
        lines.add(new WorldRender.Line(title + " 2: " + describe(roll.second()), color));
    }

    @Override
    protected void onMiddleClick() {
        if (!(mc.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof Villager villager) || !isNoviceLibrarian(villager)) return;

        RollSequence<LibrarianRoll, LibrarianRoll> sequence = tracker.sequence();
        if (!sequence.isKnown()) {
            printStatus();
            return;
        }
        if (sequence.current() != null) info("Current roll #%d: (highlight)%s", sequence.next(), describe(sequence.current()));
        info("Next roll: (highlight)%s", describe(sequence.peek(0)));
        printTarget();
    }

    @Override
    public String getInfoString() {
        if (!isLoaded() || tracker.target() == null) return null;
        if (tracker.matchesTarget(tracker.sequence().current())) return "hit";
        return tracker.targetCountdown().hit() == null ? null : "+" + tracker.targetCountdown().distance();
    }

    private String describe(LibrarianRoll roll) {
        return describe(roll.first()) + " / " + describe(roll.second());
    }

    private String describe(LibrarianRoll.Offer offer) {
        return switch (offer.kind()) {
            case Paper -> "Paper";
            case Bookshelf -> "Bookshelf";
            case EnchantedBook -> describe(offer.enchantment(), offer.level()) + " (" + offer.price() + ")";
        };
    }

    private String describe(String enchantment, int level) {
        Holder<Enchantment> holder = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(Identifier.parse(enchantment)).orElse(null);
        if (holder == null) return enchantment;
        return level == 0 ? holder.value().description().getString() : Enchantment.getFullname(holder, level).getString();
    }

    private String describeTarget() {
        return describe(tracker.target().id(), tracker.target().amount());
    }

    // Targets

    @Override
    protected void onTargetHit(RollTracker<?, ?> tracker) {
        if (shouldWarnInChat()) info("Target hit: (highlight)%s(default)! Don't break the lectern.", describe(this.tracker.sequence().current()));
        playTargetSound();
    }

    @Override
    protected void onTargetAhead(RollTracker<?, ?> tracker, long distance) {
        if (distance == 1) info("The next roll is (highlight)%s(default)!", describe(this.tracker.targetCountdown().hit().roll()));
        else info("(highlight)%s(default) comes in (highlight)%d(default) rolls.", describeTarget(), distance);
    }

    private void printTarget() {
        if (tracker.target() == null) return;

        RollTracker<LibrarianRoll, LibrarianRoll>.Countdown countdown = tracker.targetCountdown();
        String distance = !tracker.sequence().isKnown() ? "" : !countdown.isDone() ? ", searching..." : countdown.hit() == null ? ", not in the next " + getSearchHorizon() + " rolls"
            : ", in " + countdown.distance() + " roll(s): " + describe(countdown.hit().roll());
        info("Target: (highlight)%s(default)%s", describeTarget(), distance);
    }

    // Commands

    public List<Holder<Enchantment>> enchantments() {
        return mc.level == null ? List.of() : LibrarianRoll.tradeableEnchantments(mc.level.registryAccess());
    }

    /** Checks the arguments of a command and prints an error if they make no sense. */
    private boolean isValid(Identifier enchantment, int level) {
        Holder<Enchantment> holder = enchantments().stream().filter(candidate -> candidate.is(enchantment)).findFirst().orElse(null);
        if (holder == null) {
            error("Librarians don't sell (highlight)%s(default).", enchantment);
            return false;
        }
        if (level > holder.value().getMaxLevel()) {
            error("The highest level of (highlight)%s(default) is %d.", describe(enchantment.toString(), 0), holder.value().getMaxLevel());
            return false;
        }
        return true;
    }

    private boolean checkPosition() {
        if (tracker.sequence().isKnown()) return true;
        error("The position in the sequence is still unknown.");
        printNextStep();
        return false;
    }

    public void printStatus() {
        printSeed();
        printSequenceStatus("Librarian trades", tracker);
        printTarget();
        printNextStep();
    }

    private void printNextStep() {
        printNextStep(tracker, "break the lectern of a novice librarian, place it again and look at the new trades. Do this 2-3 times.",
            "set a target with " + command("villager-roll target <enchantment>") + ", or search with " + command("villager-roll <enchantment>") + ".");
    }

    @Override
    public void printHelp() {
        info("All novice librarians of a world share one random sequence, so their trades can be predicted.");
        info("1. Set the world seed with (highlight)%s(default). In singleplayer it is detected.", command("villager-roll seed <seed>"));
        info("2. Look at the trades of 2-3 new librarians in a row. To get new trades, break the lectern, place it again and wait until the villager has its job back.");
        info("3. Search for a book with (highlight)%s(default) or let the module count down with (highlight)%s(default).", command("villager-roll mending"), command("villager-roll target mending"));
        info("Trades of other players also move the sequence forward. The module notices that and corrects its position.");
        info("In a new world you can use (highlight)%s(default) instead of step 2. This only works with the normal trades, not with the trade rebalance experiment or plugins.", command("villager-roll fresh"));
        printNextStep();
    }

    public void reset() {
        tracker.sequence().reset();
        seenRolls.clear();
        info("Forgot the position in the sequence.");
    }

    public void setFresh() {
        if (seed() == null) {
            printSeed();
            return;
        }
        tracker.sequence().setFresh();
        info("Assuming that this world never had a librarian. The first roll will be (highlight)%s(default).", describe(tracker.sequence().peek(0)));
    }

    public void synchronize(int horizon) {
        if (seed() == null || tracker.sequence().observations().isEmpty()) printStatus();
        else {
            tracker.sequence().synchronize(horizon);
            info("Searching the first %d rolls...", horizon);
        }
    }

    public void setTarget(Identifier enchantment, int level) {
        if (!isValid(enchantment, level)) return;
        tracker.setTarget(new RollTracker.Target(enchantment.toString(), level));
        info("Target set to (highlight)%s(default).", describeTarget());
    }

    public void clearTarget() {
        tracker.setTarget(null);
        info("Target removed.");
    }

    /** @param maxPrice 0 for any price */
    public void search(Identifier enchantment, int level, int maxPrice) {
        if (!isValid(enchantment, level) || !checkPosition()) return;

        String id = enchantment.toString();
        long next = tracker.sequence().next();
        tracker.find(roll -> roll.offers().anyMatch(offer -> offer.isBook(id, level) && (maxPrice == 0 || offer.price() <= maxPrice)), getSearchHorizon(), 4, hits -> {
            if (hits.isEmpty()) {
                info("There is no (highlight)%s(default) in the next %d rolls.", describe(id, level), getSearchHorizon());
                return;
            }
            for (RollSequence.Hit<LibrarianRoll> hit : hits) {
                LibrarianRoll.Offer offer = hit.roll().offers().filter(candidate -> candidate.isBook(id, level)).findFirst().orElseThrow();
                info("(highlight)+%d(default): %s for (highlight)%d(default) emeralds (roll #%d)", hit.index() - next + 1, describe(id, offer.level()), offer.price(), hit.index() + 1);
            }
        });
    }

    public void printUpcoming(int rolls) {
        if (!checkPosition()) return;

        long next = tracker.sequence().next();
        tracker.find(roll -> roll.offers().anyMatch(offer -> offer.kind() == LibrarianRoll.Kind.EnchantedBook), rolls, MAX_LISTED_BOOKS, hits -> {
            info("Books in the next %d rolls:", rolls);
            for (RollSequence.Hit<LibrarianRoll> hit : hits) {
                hit.roll().offers().filter(offer -> offer.kind() == LibrarianRoll.Kind.EnchantedBook).forEach(offer ->
                    info("(highlight)+%d(default): %s for (highlight)%d(default) emeralds", hit.index() - next + 1, describe(offer.enchantment(), offer.level()), offer.price()));
            }
            if (hits.isEmpty()) info("None.");
        });
    }
}
