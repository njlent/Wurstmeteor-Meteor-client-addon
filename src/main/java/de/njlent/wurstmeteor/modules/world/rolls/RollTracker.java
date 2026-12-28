package de.njlent.wurstmeteor.modules.world.rolls;

import com.google.gson.JsonParseException;
import de.njlent.wurstmeteor.WurstMeteorAddon;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One random sequence together with everything the player wants to know about it. */
public class RollTracker<T, O> implements RollSequence.Listener {
    /**
     * What the player is waiting for.
     *
     * @param id     an enchantment or item
     * @param amount the level of the enchantment or the minimum number of items, 0 for any
     */
    public record Target(String id, int amount) {
    }

    /** Knows how far away the next matching roll is. */
    public final class Countdown {
        private final Predicate<T> filter;
        private final Runnable onDone;
        private RollSequence.Search search;
        private RollSequence.Hit<T> hit;
        private long next = -1;
        private int horizon;
        private boolean done;

        private Countdown(Predicate<T> filter, Runnable onDone) {
            this.filter = filter;
            this.onDone = onDone;
        }

        private void update(int horizon) {
            if (!sequence.isKnown()) {
                reset();
                return;
            }
            if (sequence.next() == next && horizon == this.horizon) return;

            boolean stillAhead = done && hit != null && hit.index() >= sequence.next() && sequence.next() > next && horizon == this.horizon;
            next = sequence.next();
            this.horizon = horizon;
            if (stillAhead) {
                onDone.run();
                return;
            }

            if (search != null) search.cancel();
            hit = null;
            done = false;
            search = sequence.find(filter, horizon, 1, hits -> {
                hit = hits.isEmpty() ? null : hits.getFirst();
                done = true;
                onDone.run();
            });
        }

        private void reset() {
            if (search != null) search.cancel();
            search = null;
            hit = null;
            next = -1;
            done = false;
        }

        /** The next matching roll, or null if there is none in range. */
        public RollSequence.Hit<T> hit() {
            return hit;
        }

        public boolean isDone() {
            return done;
        }

        /** 1 if it is the next roll. */
        public long distance() {
            return hit.index() - sequence.next() + 1;
        }
    }

    private final RollModule module;
    private final String key;
    private final String name;
    private final Class<O> observationClass;
    private final BiPredicate<Target, T> targetFilter;
    private final RollSequence<T, O> sequence;
    private final List<Countdown> countdowns = new ArrayList<>();
    private RollStorage.WorldData world;
    private Target target;
    private Countdown targetCountdown;
    private long lastHitWarning = -1;
    private RollSequence.Search commandSearch;

    /** @param name is put in front of all messages, empty if the module has only one sequence */
    RollTracker(RollModule module, String key, String name, RollSequence.Type<T, O> type, Class<O> observationClass, BiPredicate<Target, T> targetFilter) {
        this.module = module;
        this.key = key;
        this.name = name;
        this.observationClass = observationClass;
        this.targetFilter = targetFilter;
        sequence = new RollSequence<>(type, this);
    }

    public RollSequence<T, O> sequence() {
        return sequence;
    }

    public Target target() {
        return target;
    }

    public Countdown targetCountdown() {
        return targetCountdown;
    }

    /** Creates a countdown that is only updated when asked to. */
    Countdown createCountdown(Predicate<T> filter) {
        Countdown countdown = new Countdown(filter, () -> {
        });
        countdowns.add(countdown);
        return countdown;
    }

    void update(Countdown countdown) {
        countdown.update(module.getSearchHorizon());
    }

    void tick() {
        if (targetCountdown != null) update(targetCountdown);
    }

    public void observe(O observation) {
        sequence.observe(observation, module.getSynchronizationHorizon());
    }

    /** Looks for rolls in the future on behalf of a command. */
    public void find(Predicate<T> filter, int horizon, int limit, Consumer<List<RollSequence.Hit<T>>> onDone) {
        if (commandSearch != null) commandSearch.cancel();
        commandSearch = sequence.find(filter, horizon, limit, onDone);
    }

    public void setTarget(Target target) {
        this.target = target;
        if (targetCountdown != null) targetCountdown.reset();
        targetCountdown = target == null ? null : new Countdown(roll -> targetFilter.test(target, roll), this::warnAboutTarget);
        lastHitWarning = -1;
        save();
    }

    public boolean matchesTarget(T roll) {
        return target != null && roll != null && targetFilter.test(target, roll);
    }

    private void warnAboutTarget() {
        if (targetCountdown.hit() != null) module.warnAboutTarget(this, targetCountdown);
    }

    @Override
    public void message(String message) {
        module.info("%s", name.isEmpty() ? message : name + ": " + message);
    }

    @Override
    public void onChanged() {
        if (sequence.status() != RollSequence.Status.Synchronized) {
            countdowns.forEach(Countdown::reset);
            if (targetCountdown != null) targetCountdown.reset();
        } else if (matchesTarget(sequence.current()) && lastHitWarning != sequence.next()) {
            lastHitWarning = sequence.next();
            module.onTargetHit(this);
        }
        save();
    }

    // Storage

    void load(RollStorage.WorldData world, Long seed) {
        this.world = world;
        RollStorage.SequenceData data = world.sequences.get(key);
        if (data == null) {
            sequence.setSeed(seed, module.getSynchronizationHorizon());
            return;
        }

        List<O> observations = new ArrayList<>();
        try {
            data.observations.forEach(json -> observations.add(RollStorage.GSON.fromJson(json, observationClass)));
        } catch (JsonParseException e) {
            WurstMeteorAddon.LOG.warn("Could not read the saved observations of {}", key, e);
        }

        if (data.target != null) setTarget(data.target);
        sequence.setSeed(seed, module.getSynchronizationHorizon());
        // A position is worthless with any other seed.
        boolean sameSeed = seed != null && seed.equals(data.seed);
        sequence.restore(sameSeed ? data.next : -1, sameSeed ? data.status : RollSequence.Status.Searching, observations, module.getSynchronizationHorizon());
    }

    void setSeed(Long seed) {
        sequence.setSeed(seed, module.getSynchronizationHorizon());
        save();
    }

    void save() {
        // While searching there is nothing new to remember, and the old position might still be needed.
        if (world == null || sequence.status() == RollSequence.Status.Searching) return;

        RollStorage.SequenceData data = new RollStorage.SequenceData();
        data.seed = module.seed();
        data.next = sequence.next();
        data.status = sequence.status();
        for (O observation : sequence.observations()) data.observations.add(RollStorage.GSON.toJsonTree(observation, observationClass));
        data.target = target;
        world.sequences.put(key, data);
        RollStorage.save();
    }

    void close() {
        save();
        sequence.cancel();
        countdowns.forEach(Countdown::reset);
        if (targetCountdown != null) targetCountdown.reset();
        if (commandSearch != null) commandSearch.cancel();
        world = null;
    }
}
