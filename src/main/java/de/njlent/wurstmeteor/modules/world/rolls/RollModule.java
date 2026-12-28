package de.njlent.wurstmeteor.modules.world.rolls;

import com.mojang.blaze3d.platform.InputConstants;
import de.njlent.wurstmeteor.WurstMeteorAddon;
import meteordevelopment.meteorclient.events.game.GameJoinedEvent;
import meteordevelopment.meteorclient.events.meteor.MouseClickEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.config.Config;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.input.KeyAction;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Predicate;

/** Base class for modules that predict results of the server's random sequences. */
public abstract class RollModule extends Module {
    private static final Set<Long> WARNING_DISTANCES = Set.of(1L, 2L, 5L, 10L, 20L);

    protected final SettingGroup sgGeneral = settings.getDefaultGroup();
    protected final SettingGroup sgWarnings = settings.createGroup("Warnings");
    protected final SettingGroup sgDisplay = settings.createGroup("Display");

    private final Setting<String> worldSeed = sgGeneral.add(new StringSetting.Builder()
        .name("world-seed")
        .description("The seed of the current world. It is saved for every server. Not needed in singleplayer.")
        .placeholder("unknown")
        .wide()
        .onChanged(this::onSeedEntered)
        .build()
    );

    private final Setting<Integer> searchHorizon = sgGeneral.add(new IntSetting.Builder()
        .name("search-horizon")
        .description("How far to look into the future when searching for something.")
        .defaultValue(1000)
        .range(100, 1_000_000)
        .sliderRange(100, 100_000)
        .build()
    );

    private final Setting<Integer> synchronizationHorizon = sgGeneral.add(new IntSetting.Builder()
        .name("synchronization-horizon")
        .description("How many positions to try when finding out how often the sequence was used before.")
        .defaultValue(100_000)
        .range(1000, 1_000_000)
        .sliderRange(1000, 1_000_000)
        .build()
    );

    private final Setting<Boolean> chatWarnings = sgWarnings.add(new BoolSetting.Builder()
        .name("chat-warnings")
        .description("Tells you when your target is close.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> soundWarnings = sgWarnings.add(new BoolSetting.Builder()
        .name("sound-warnings")
        .description("Plays a sound when you hit your target.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> warningDistance = sgWarnings.add(new IntSetting.Builder()
        .name("warning-distance")
        .description("How early to warn you about your target.")
        .defaultValue(5)
        .range(1, 20)
        .sliderRange(1, 20)
        .visible(chatWarnings::get)
        .build()
    );

    private final Setting<Boolean> middleClickInfo = sgDisplay.add(new BoolSetting.Builder()
        .name("middle-click-info")
        .description("Prints the prediction to the chat when you middle-click.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> predictionEsp = sgDisplay.add(new BoolSetting.Builder()
        .name("prediction-esp")
        .description("Shows the prediction in the world.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Integer> maxDistance = sgDisplay.add(new IntSetting.Builder()
        .name("max-distance")
        .description("How far away predictions are shown. 0 for unlimited.")
        .defaultValue(160)
        .range(0, 256)
        .sliderRange(0, 256)
        .visible(predictionEsp::get)
        .build()
    );

    private final Setting<Double> overlayScale = sgDisplay.add(new DoubleSetting.Builder()
        .name("overlay-scale")
        .description("Size of the predictions.")
        .defaultValue(0.5)
        .range(0.5, 2)
        .sliderRange(0.5, 2)
        .visible(predictionEsp::get)
        .build()
    );

    private List<RollTracker<?, ?>> trackers = List.of();
    private RollStorage.WorldData world;
    private int seedVersion;
    private boolean updatingSeedSetting;

    protected RollModule(String name, String description) {
        super(WurstMeteorAddon.CATEGORY, name, description);
    }

    protected abstract List<RollTracker<?, ?>> createTrackers(RegistryAccess registries);

    protected RollTracker<LibrarianRoll, LibrarianRoll> createLibrarianTracker(RegistryAccess registries) {
        return new RollTracker<>(this, "librarian", "", new RollSequence.Type<>(LibrarianRoll.SEQUENCE, LibrarianRoll.roller(registries), LibrarianRoll::equals, "roll", true),
            LibrarianRoll.class, (target, roll) -> roll.offers().anyMatch(offer -> offer.isBook(target.id(), target.amount())));
    }

    protected RollTracker<VaultRoll, VaultObservation> createVaultTracker(boolean ominous, RegistryAccess registries) {
        return new RollTracker<>(this, ominous ? "ominous-vault" : "vault", ominous ? "Ominous vaults" : "Normal vaults",
            new RollSequence.Type<>(VaultRoll.sequence(ominous), VaultRoll.roller(ominous, registries), VaultObservation::matches, "opening", false),
            VaultObservation.class, (target, roll) -> roll.count(BuiltInRegistries.ITEM.getValue(Identifier.parse(target.id()))) >= Math.max(1, target.amount()));
    }

    protected static <T, O> RollTracker<T, O>.Countdown createCountdown(RollTracker<T, O> tracker, Predicate<T> filter) {
        return tracker.createCountdown(filter);
    }

    protected static <T, O> void updateCountdown(RollTracker<T, O> tracker, RollTracker<T, O>.Countdown countdown) {
        tracker.update(countdown);
    }

    protected abstract void onTargetHit(RollTracker<?, ?> tracker);

    protected abstract void onTargetAhead(RollTracker<?, ?> tracker, long distance);

    protected abstract void onMiddleClick();

    /** Tells the player how to use the module. */
    public abstract void printHelp();

    public int getSearchHorizon() {
        return searchHorizon.get();
    }

    public int getSynchronizationHorizon() {
        return synchronizationHorizon.get();
    }

    protected boolean isEspEnabled() {
        return predictionEsp.get();
    }

    protected double labelScale() {
        return overlayScale.get();
    }

    protected boolean isInRange(Vec3 pos) {
        return maxDistance.get() == 0 || pos.closerThan(mc.player.position(), maxDistance.get());
    }

    protected static String command(String arguments) {
        return Config.get().prefix.get() + arguments;
    }

    // Lifecycle

    @Override
    public void onActivate() {
        unload();
    }

    @Override
    public void onDeactivate() {
        unload();
    }

    @EventHandler
    private void onGameJoined(GameJoinedEvent event) {
        unload();
    }

    private void unload() {
        trackers.forEach(RollTracker::close);
        trackers = List.of();
        world = null;
    }

    /** Whether the module knows which world this is. */
    public boolean isLoaded() {
        return isActive() && world != null;
    }

    private void load() {
        world = RollStorage.currentWorld();
        trackers = createTrackers(mc.level.registryAccess());
        updateSeedSetting();
        trackers.forEach(tracker -> tracker.load(world, seed()));
        seedVersion = RollStorage.seedVersion();
    }

    @EventHandler
    private void onRollTick(TickEvent.Post event) {
        if (mc.level == null || mc.player == null) return;

        if (world == null) load();
        if (seedVersion != RollStorage.seedVersion()) {
            seedVersion = RollStorage.seedVersion();
            updateSeedSetting();
            trackers.forEach(tracker -> tracker.setSeed(seed()));
        }
        trackers.forEach(RollTracker::tick);
    }

    // World seed

    /** Returns null if the seed is unknown. */
    public Long seed() {
        if (world != null && world.seed != null) return world.seed;
        return mc.getSingleplayerServer() == null ? null : (Long) mc.getSingleplayerServer().overworld().getSeed();
    }

    public boolean isSeedManual() {
        return world != null && world.seed != null;
    }

    private void onSeedEntered(String text) {
        // The setting is also changed when Meteor loads its config, but there is no world at that point.
        if (updatingSeedSetting || mc.level == null) return;
        setSeed(text);
    }

    /** Reads a seed in the same way as the world creation screen. Blank text removes the saved seed. */
    public void setSeed(String text) {
        OptionalLong parsed = WorldOptions.parseSeed(text);
        RollStorage.setSeed(RollStorage.currentWorld(), parsed.isPresent() ? (Long) parsed.getAsLong() : null);
    }

    private void updateSeedSetting() {
        updatingSeedSetting = true;
        worldSeed.set(world.seed == null ? "" : Long.toString(world.seed));
        updatingSeedSetting = false;
    }

    // Targets

    void warnAboutTarget(RollTracker<?, ?> tracker, RollTracker<?, ?>.Countdown countdown) {
        long distance = countdown.distance();
        if (chatWarnings.get() && distance <= warningDistance.get() && WARNING_DISTANCES.contains(distance)) onTargetAhead(tracker, distance);
    }

    protected boolean shouldWarnInChat() {
        return chatWarnings.get();
    }

    protected void playTargetSound() {
        if (!soundWarnings.get()) return;
        mc.getSoundManager().play(SimpleSoundInstance.forUI(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.EXPERIENCE_ORB_PICKUP), 1.35f, 0.8f));
    }

    @EventHandler
    private void onMouseClick(MouseClickEvent event) {
        if (!middleClickInfo.get() || !isLoaded() || mc.gui.screen() != null) return;
        if (event.action == KeyAction.Press && event.button() == InputConstants.MOUSE_BUTTON_MIDDLE) onMiddleClick();
    }

    /** Prints what the player has to do next. */
    protected void printNextStep(RollTracker<?, ?> tracker, String observeHint, String searchHint) {
        if (seed() == null) {
            info("Next step: set the world seed with (highlight)%s(default).", command(name + " seed <seed>"));
            return;
        }
        info("Next step: %s", switch (tracker.sequence().status()) {
            case Unknown, Verifying, Ambiguous, Fresh -> observeHint;
            case Searching -> "wait until the search is done.";
            case Synchronized -> searchHint;
        });
    }

    protected void printSequenceStatus(String title, RollTracker<?, ?> tracker) {
        RollSequence<?, ?> sequence = tracker.sequence();
        String details = switch (sequence.status()) {
            case Searching -> ", trying up to " + sequence.lastHorizon() + " positions";
            case Ambiguous -> ", " + sequence.candidateCount() + " possible positions";
            default -> sequence.isKnown() ? ", (highlight)" + sequence.next() + "(default) used so far" : "";
        };
        info("%s: (highlight)%s(default)%s, %d recorded in a row.", title, sequence.status(), details, sequence.observations().size());
    }

    public void printSeed() {
        if (seed() == null) info("The world seed is unknown. Set it with (highlight)%s(default).", command(name + " seed <seed>"));
        else info("World seed: (highlight)%d(default)%s", seed(), isSeedManual() ? "" : " (detected)");
    }
}
