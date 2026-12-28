package de.njlent.wurstmeteor.modules.world;

import de.njlent.wurstmeteor.modules.world.rolls.RollModule;
import de.njlent.wurstmeteor.modules.world.rolls.RollSequence;
import de.njlent.wurstmeteor.modules.world.rolls.RollTracker;
import de.njlent.wurstmeteor.modules.world.rolls.VaultObservation;
import de.njlent.wurstmeteor.modules.world.rolls.VaultRoll;
import de.njlent.wurstmeteor.util.WorldRender;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.BlockUpdateEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.VaultBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultBlockEntity;
import net.minecraft.world.level.block.entity.vault.VaultState;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Predicts the loot of trial chamber vaults. The server uses one random sequence for all normal vaults, and another one for all ominous vaults. */
public class VaultRollModule extends RollModule {
    private static final int MAX_LISTED_OPENINGS = 60;
    private static final int VAULT_SEARCH_INTERVAL = 10;
    // Vaults throw out one item per second.
    private static final long CAPTURE_TIMEOUT_MS = 30_000;
    // Where items appear above the vault, see VaultState.ejectResultItem and DropItemDispenseBehavior.spawnItem.
    private static final double EJECT_HEIGHT = 1.2;
    private static final double EJECT_TOLERANCE = 0.35;

    private static final Color NORMAL_COLOR = new Color(85, 255, 170);
    private static final Color OMINOUS_COLOR = new Color(255, 102, 136);
    private static final Color TARGET_COLOR = new Color(255, 220, 80);
    private static final Color NOTE_COLOR = new Color(190, 190, 190);

    public enum Mode {
        Normal,
        Ominous
    }

    /** An open vault that is still throwing out items. */
    private static final class Capture {
        private final Mode mode;
        private final long start = System.currentTimeMillis();
        private final Map<Integer, ItemStack> items = new LinkedHashMap<>();
        private boolean finished;

        private Capture(Mode mode) {
            this.mode = mode;
        }
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
        .name("mode")
        .description("Which kind of vault commands are about.")
        .defaultValue(Mode.Ominous)
        .build()
    );

    private final Setting<Boolean> autoObserve = sgGeneral.add(new BoolSetting.Builder()
        .name("auto-observe")
        .description("Recognizes the loot of vaults that are opened near you, even by other players.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> shownOpenings = sgDisplay.add(new IntSetting.Builder()
        .name("shown-openings")
        .description("How many future openings are shown above vaults.")
        .defaultValue(1)
        .range(1, 5)
        .sliderRange(1, 5)
        .visible(this::isEspEnabled)
        .build()
    );

    private final Setting<Boolean> heavyCoreCountdown = sgDisplay.add(new BoolSetting.Builder()
        .name("heavy-core-countdown")
        .description("Shows how many ominous vaults have to be opened until the next heavy core.")
        .defaultValue(true)
        .visible(this::isEspEnabled)
        .build()
    );

    private final Map<BlockPos, Capture> captures = new LinkedHashMap<>();
    private final Set<Integer> knownItems = new HashSet<>();
    private final Map<Mode, RollTracker<VaultRoll, VaultObservation>> trackers = new HashMap<>();
    private RollTracker<VaultRoll, VaultObservation>.Countdown heavyCore;
    private List<BlockPos> vaults = List.of();
    private int timer;

    public VaultRollModule() {
        super("vault-roll", "Predicts the loot of trial chamber vaults. Needs the world seed.");
    }

    @Override
    protected List<RollTracker<?, ?>> createTrackers(RegistryAccess registries) {
        captures.clear();
        knownItems.clear();
        vaults = List.of();
        timer = 0;
        for (Mode mode : Mode.values()) trackers.put(mode, createVaultTracker(mode == Mode.Ominous, registries));
        heavyCore = createCountdown(trackers.get(Mode.Ominous), roll -> roll.count(Items.HEAVY_CORE) > 0);
        return List.copyOf(trackers.values());
    }

    private static Mode modeOf(BlockState state) {
        return state.getValue(VaultBlock.OMINOUS) ? Mode.Ominous : Mode.Normal;
    }

    private RollTracker<VaultRoll, VaultObservation> selected() {
        return trackers.get(mode.get());
    }

    // Loot

    @EventHandler
    private void onBlockUpdate(BlockUpdateEvent event) {
        if (!autoObserve.get() || !isLoaded()) return;

        VaultState oldState = event.oldState != null && event.oldState.getBlock() instanceof VaultBlock ? event.oldState.getValue(VaultBlock.STATE) : null;
        VaultState newState = event.newState.getBlock() instanceof VaultBlock ? event.newState.getValue(VaultBlock.STATE) : null;
        if (oldState == newState) return;

        BlockPos pos = event.pos.immutable();
        if (newState == VaultState.UNLOCKING) captures.put(pos, new Capture(modeOf(event.newState)));
        else if (oldState == VaultState.EJECTING && captures.containsKey(pos)) captures.get(pos).finished = true;
        // The vault was broken or unloaded.
        else if (newState == null) captures.remove(pos);
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (!isLoaded() || mc.level == null || mc.player == null) return;

        captureItems();
        finishCaptures();

        if (--timer <= 0) {
            timer = VAULT_SEARCH_INTERVAL;
            vaults = isEspEnabled() ? findVaults() : List.of();
        }
        if (isEspEnabled() && heavyCoreCountdown.get()) updateCountdown(trackers.get(Mode.Ominous), heavyCore);
    }

    private void captureItems() {
        if (captures.isEmpty()) {
            knownItems.clear();
            return;
        }

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof ItemEntity item) || item.getItem().isEmpty() || !knownItems.add(item.getId())) continue;

            // Stacks can merge later, so only the first moment counts.
            for (Map.Entry<BlockPos, Capture> capture : captures.entrySet()) {
                Vec3 origin = Vec3.atBottomCenterOf(capture.getKey()).add(0, EJECT_HEIGHT, 0);
                if (Math.abs(item.xo - origin.x) < EJECT_TOLERANCE && Math.abs(item.yo - origin.y) < EJECT_TOLERANCE && Math.abs(item.zo - origin.z) < EJECT_TOLERANCE) {
                    capture.getValue().items.put(item.getId(), item.getItem().copy());
                }
            }
        }
    }

    private void finishCaptures() {
        long now = System.currentTimeMillis();
        captures.values().removeIf(capture -> now - capture.start > CAPTURE_TIMEOUT_MS);

        // The loot is decided when the vault is opened, so an older opening always comes first.
        Set<Mode> waiting = new HashSet<>();
        for (BlockPos pos : List.copyOf(captures.keySet())) {
            Capture capture = captures.get(pos);
            if (!capture.finished) waiting.add(capture.mode);
            if (!capture.finished || waiting.contains(capture.mode)) continue;

            captures.remove(pos);
            if (!capture.items.isEmpty()) trackers.get(capture.mode).observe(VaultObservation.of(List.copyOf(capture.items.values())));
        }
    }

    private List<BlockPos> findVaults() {
        List<BlockPos> found = new ArrayList<>();
        for (BlockEntity blockEntity : Utils.blockEntities()) {
            if (blockEntity instanceof VaultBlockEntity && isInRange(Vec3.atCenterOf(blockEntity.getBlockPos()))) found.add(blockEntity.getBlockPos());
        }
        return found;
    }

    // Display

    @EventHandler
    private void onRender(Render2DEvent event) {
        if (!isEspEnabled() || !isLoaded() || vaults.isEmpty()) return;

        Map<Mode, List<WorldRender.Line>> labels = new HashMap<>();
        for (BlockPos pos : vaults) {
            BlockState state = mc.level.getBlockState(pos);
            if (!(state.getBlock() instanceof VaultBlock)) continue;

            Mode vaultMode = modeOf(state);
            if (!trackers.get(vaultMode).sequence().isKnown()) continue;
            WorldRender.label(event, Vec3.atCenterOf(pos).add(0, 0.85, 0), labelScale(), labels.computeIfAbsent(vaultMode, this::createLabel));
        }
    }

    private List<WorldRender.Line> createLabel(Mode mode) {
        RollTracker<VaultRoll, VaultObservation> tracker = trackers.get(mode);
        RollSequence<VaultRoll, VaultObservation> sequence = tracker.sequence();
        List<WorldRender.Line> lines = new ArrayList<>();
        lines.add(new WorldRender.Line(mode == Mode.Ominous ? "Ominous vault" : "Vault", mode == Mode.Ominous ? OMINOUS_COLOR : NORMAL_COLOR));

        for (int i = 0; i < shownOpenings.get(); i++) {
            VaultRoll roll = sequence.peek(i);
            Color color = tracker.matchesTarget(roll) ? TARGET_COLOR : Color.WHITE;
            lines.add(new WorldRender.Line("Opening #" + (sequence.next() + i + 1), NOTE_COLOR));
            for (ItemStack stack : roll.stacks()) lines.add(new WorldRender.Line(VaultRoll.describe(stack), color));
        }

        if (mode == Mode.Ominous && heavyCoreCountdown.get()) lines.add(new WorldRender.Line("Heavy core: " + describeDistance(heavyCore), NOTE_COLOR));
        return lines;
    }

    private String describeDistance(RollTracker<VaultRoll, VaultObservation>.Countdown countdown) {
        if (!countdown.isDone()) return "searching...";
        if (countdown.hit() == null) return "not in the next " + getSearchHorizon() + " openings";
        return countdown.distance() == 1 ? "next opening" : "in " + countdown.distance() + " openings (#" + (countdown.hit().index() + 1) + ")";
    }

    @Override
    protected void onMiddleClick() {
        if (!(mc.hitResult instanceof BlockHitResult hit)) return;
        BlockState state = mc.level.getBlockState(hit.getBlockPos());
        if (!(state.getBlock() instanceof VaultBlock)) return;

        RollSequence<VaultRoll, VaultObservation> sequence = trackers.get(modeOf(state)).sequence();
        if (!sequence.isKnown()) {
            printStatus();
            return;
        }
        info("%s vault, opening #%d: (highlight)%s", modeOf(state), sequence.next() + 1, sequence.peek(0).describe());
    }

    @Override
    public String getInfoString() {
        if (!isLoaded() || selected().target() == null || selected().targetCountdown().hit() == null) return null;
        return mode.get() + " +" + selected().targetCountdown().distance();
    }

    // Targets

    @Override
    protected void onTargetHit(RollTracker<?, ?> tracker) {
        if (shouldWarnInChat()) info("This vault contained your target.");
        playTargetSound();
    }

    @Override
    protected void onTargetAhead(RollTracker<?, ?> tracker, long distance) {
        for (Map.Entry<Mode, RollTracker<VaultRoll, VaultObservation>> entry : trackers.entrySet()) {
            if (entry.getValue() != tracker) continue;

            VaultRoll roll = entry.getValue().targetCountdown().hit().roll();
            if (distance == 1) info("The next (highlight)%s(default) vault contains your target: %s", entry.getKey(), roll.describe());
            else info("(highlight)%s(default) comes in (highlight)%d(default) %s vaults.", describeTarget(entry.getValue()), distance, entry.getKey());
        }
    }

    private static String describeTarget(RollTracker<?, ?> tracker) {
        String item = itemOf(Identifier.parse(tracker.target().id())).getDefaultInstance().getHoverName().getString();
        return tracker.target().amount() > 1 ? tracker.target().amount() + "x " + item : item;
    }

    private static Item itemOf(Identifier id) {
        return BuiltInRegistries.ITEM.getValue(id);
    }

    // Commands

    public Mode getMode() {
        return mode.get();
    }

    public void setMode(Mode mode) {
        this.mode.set(mode);
        info("Commands are now about (highlight)%s(default) vaults.", mode);
    }

    public List<Item> possibleItems() {
        return mc.level == null ? List.of() : VaultRoll.possibleItems(mode.get() == Mode.Ominous, mc.level.registryAccess());
    }

    private boolean isValid(Identifier item) {
        if (possibleItems().contains(itemOf(item))) return true;
        error("(highlight)%s(default) vaults don't contain (highlight)%s(default).", mode.get(), item);
        return false;
    }

    private boolean checkPosition() {
        if (selected().sequence().isKnown()) return true;
        error("The position of %s vaults is still unknown.", mode.get());
        printNextStep();
        return false;
    }

    public void printStatus() {
        printSeed();
        for (Mode mode : Mode.values()) {
            RollTracker<VaultRoll, VaultObservation> tracker = trackers.get(mode);
            printSequenceStatus(mode + " vaults", tracker);
            if (tracker.target() != null) info("Target for %s vaults: (highlight)%s(default)%s", mode, describeTarget(tracker), tracker.sequence().isKnown() ? ", " + describeDistance(tracker.targetCountdown()) : "");
        }
        info("Selected mode: (highlight)%s", mode.get());
        printNextStep();
    }

    private void printNextStep() {
        printNextStep(selected(), "open 1-2 " + mode.get().name().toLowerCase() + " vaults and let all items come out.",
            "set a target with " + command("vault-roll target <item>") + ", or search with " + command("vault-roll search <item>") + ".");
    }

    @Override
    public void printHelp() {
        info("All normal vaults of a world share one random sequence and all ominous vaults share another one, so their loot can be predicted.");
        info("1. Set the world seed with (highlight)%s(default). In singleplayer it is detected.", command("vault-roll seed <seed>"));
        info("2. Open 1-2 vaults and stay close until all items have come out. If something was missed, enter it with (highlight)%s(default). The counts are optional.",
            command("vault-roll observe ominous emerald=7,wind_charge=12,diamond=2"));
        info("3. Search with (highlight)%s(default), let the module count down with (highlight)%s(default), or list the next openings with (highlight)%s(default).",
            command("vault-roll search heavy_core"), command("vault-roll target heavy_core"), command("vault-roll next 10"));
        info("Vaults opened by other players also move the sequence forward. The module notices that and corrects its position.");
        info("If nobody has ever opened such a vault in this world, you can use (highlight)%s(default) instead of step 2.", command("vault-roll fresh"));
        printNextStep();
    }

    public void reset() {
        selected().sequence().reset();
        info("Forgot the position of %s vaults.", mode.get());
    }

    public void resetAll() {
        trackers.values().forEach(tracker -> tracker.sequence().reset());
        info("Forgot the positions of all vaults.");
    }

    public void setFresh(Mode mode) {
        if (seed() == null) {
            printSeed();
            return;
        }
        trackers.get(mode).sequence().setFresh();
        info("Assuming that no %s vault was ever opened. The first one will contain (highlight)%s(default).", mode, trackers.get(mode).sequence().peek(0).describe());
    }

    public void synchronize(int horizon) {
        if (seed() == null || selected().sequence().observations().isEmpty()) {
            printStatus();
            return;
        }
        selected().sequence().synchronize(horizon);
        info("Searching the first %d openings...", horizon);
    }

    public void observe(Mode mode, String items) {
        VaultObservation observation;
        try {
            observation = VaultObservation.parse(items);
        } catch (IllegalArgumentException e) {
            error("%s", e.getMessage());
            return;
        }
        trackers.get(mode).observe(observation);
    }

    public void setTarget(Identifier item, int count) {
        if (!isValid(item)) return;
        selected().setTarget(new RollTracker.Target(item.toString(), count));
        info("Target for %s vaults set to (highlight)%s(default).", mode.get(), describeTarget(selected()));
    }

    public void clearTarget() {
        selected().setTarget(null);
        info("Removed the target for %s vaults.", mode.get());
    }

    public void search(Identifier item, int count) {
        if (!isValid(item) || !checkPosition()) return;

        long next = selected().sequence().next();
        selected().find(roll -> roll.count(itemOf(item)) >= Math.max(1, count), getSearchHorizon(), 4, hits -> {
            if (hits.isEmpty()) info("Not found in the next %d openings.", getSearchHorizon());
            hits.forEach(hit -> printOpening(hit, next));
        });
    }

    public void printUpcoming(int openings) {
        if (!checkPosition()) return;

        long next = selected().sequence().next();
        int shown = Math.min(openings, MAX_LISTED_OPENINGS);
        selected().find(roll -> true, shown, shown, hits -> {
            info("The next %d %s vaults:", shown, mode.get());
            hits.forEach(hit -> printOpening(hit, next));
        });
    }

    private void printOpening(RollSequence.Hit<VaultRoll> hit, long next) {
        info("(highlight)+%d(default) (#%d): %s", hit.index() - next + 1, hit.index() + 1, hit.roll().describe());
    }
}
