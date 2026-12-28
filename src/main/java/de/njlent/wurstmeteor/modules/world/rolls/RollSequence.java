package de.njlent.wurstmeteor.modules.world.rolls;

import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Follows a random sequence of the server. Since the sequence only depends on the world seed, seeing a few results in a row is enough to
 * find out how often it was used so far, and from then on every result is known in advance.
 *
 * @param <T> a result that the sequence produces
 * @param <O> what the player can see of a result
 */
public class RollSequence<T, O> {
    private static final int MAX_OBSERVATIONS = 8;
    private static final int MAX_SAVED_CANDIDATES = 16;
    private static final int CANCEL_CHECK_INTERVAL = 1024;
    private static final int GAP_SEARCH_LIMIT = 1000;
    // Other players rarely use up more rolls than this between two of ours.
    private static final int LIKELY_GAP = 50;
    // Enough results in a row to rule out a coincidence.
    private static final int SAFE_STREAK = 3;

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, task -> {
        Thread thread = new Thread(task, "Wurst Roll Search");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    public enum Status {
        Unknown("unknown"),
        Searching("searching"),
        Ambiguous("ambiguous"),
        Fresh("assumed to be fresh"),
        Verifying("found, waiting for confirmation"),
        Synchronized("synchronized");

        private final String description;

        Status(String description) {
            this.description = description;
        }

        @Override
        public String toString() {
            return description;
        }
    }

    /** Receives everything that happens to the sequence, always on the main thread. */
    public interface Listener {
        void message(String message);

        /** Called when the position, the status or the observations have changed. */
        void onChanged();
    }

    /**
     * @param sequence      the id of the random sequence
     * @param roller        does exactly the same as the server, including the order of all random numbers
     * @param matcher       checks if a result looks like an observation
     * @param noun          what a single result is called in messages
     * @param canBeOutdated whether players can come across results that were rolled a long time ago
     */
    public record Type<T, O>(Identifier sequence, Function<RandomSource, T> roller, BiPredicate<O, T> matcher, String noun, boolean canBeOutdated) {
    }

    /** @param index the number of the roll, starting at 0 */
    public record Hit<T>(long index, T roll) {
    }

    public static final class Search {
        private volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }
    }

    private record Candidate<T>(RollCursor<T> next, T roll) {
    }

    private record ScanResult<T>(List<Candidate<T>> candidates, int count, int streak) {
    }

    private final Type<T, O> type;
    private final Listener listener;

    private Long seed;
    private Status status = Status.Unknown;
    private final List<O> observations = new ArrayList<>();
    private int candidateCount;
    private int lastHorizon;

    /** Points to the next roll, null while the position is unknown. */
    private RollCursor<T> cursor;
    private T current;
    private RollCursor<T> previewCursor;
    private final List<T> preview = new ArrayList<>();

    /** The position can't be lower than this, unless the world was reset to a backup. */
    private long lowerBound;
    private boolean sawOutdatedRoll;
    private Search synchronization = new Search();

    public RollSequence(Type<T, O> type, Listener listener) {
        this.type = type;
        this.listener = listener;
    }

    public Status status() {
        return status;
    }

    public List<O> observations() {
        return List.copyOf(observations);
    }

    public int candidateCount() {
        return candidateCount;
    }

    public int lastHorizon() {
        return lastHorizon;
    }

    public boolean isKnown() {
        return cursor != null;
    }

    /** The number of the next roll, starting at 0. This is also how many rolls the server has used up. */
    public long next() {
        return cursor == null ? -1 : cursor.index();
    }

    /** The last roll that was used up, or null if there wasn't one yet. */
    public T current() {
        return current;
    }

    /** A roll in the future, 0 is the next one. */
    public T peek(int offset) {
        if (previewCursor == null) previewCursor = cursor.copy();
        while (preview.size() <= offset) preview.add(previewCursor.next());
        return preview.get(offset);
    }

    public void setSeed(Long seed, int horizon) {
        cancel();
        this.seed = seed;
        forgetPosition(Status.Unknown);
        lowerBound = 0;
        // What we have seen is still true if only the seed was wrong.
        if (seed != null && !observations.isEmpty()) synchronize(horizon);
    }

    public void reset() {
        cancel();
        observations.clear();
        forgetPosition(Status.Unknown);
        lowerBound = 0;
        listener.onChanged();
    }

    /** Assumes that the sequence was never used before. */
    public void setFresh() {
        cancel();
        observations.clear();
        lowerBound = 0;
        moveTo(RollCursor.atStart(seed, type.sequence(), type.roller()), null, Status.Fresh);
        listener.onChanged();
    }

    /** Continues where we left off in an earlier session. */
    public void restore(long next, Status status, List<O> observations, int horizon) {
        cancel();
        this.observations.clear();
        this.observations.addAll(observations);
        if (next < 0 || seed == null) {
            if (seed != null && !observations.isEmpty() && status != Status.Unknown) synchronize(horizon);
            return;
        }

        lowerBound = next;
        forgetPosition(Status.Searching);
        RollCursor<T> start = RollCursor.atStart(seed, type.sequence(), type.roller());
        run(search -> {
            T last = null;
            while (start.index() < next) {
                if (start.index() % CANCEL_CHECK_INTERVAL == 0 && search.cancelled) return null;
                last = start.next();
            }
            return new Candidate<>(start, last);
        }, position -> {
            moveTo(position.next(), position.roll(), status);
            listener.onChanged();
        });
    }

    /** Stops all background work. */
    public void cancel() {
        synchronization.cancel();
    }

    // Observations

    public void observe(O observation, int horizon) {
        observations.add(observation);
        if (observations.size() > MAX_OBSERVATIONS) observations.removeFirst();

        if (seed == null) {
            listener.message("Recorded this " + type.noun() + ", but the world seed is unknown.");
            listener.onChanged();
            return;
        }

        if (cursor != null) {
            if (type.matcher().test(observation, peek(0))) {
                boolean confirmed = status != Status.Synchronized;
                advance();
                if (confirmed) listener.message("Synchronized. This was " + type.noun() + " #" + next() + ".");
                listener.onChanged();
                return;
            }

            if (status == Status.Synchronized) {
                recover(observation, horizon);
                return;
            }
            listener.message(status == Status.Fresh ? "This is not the first " + type.noun() + " of this world. Searching for the right position..."
                : "This doesn't match the position that was found before. Searching again...");
        } else if (status != Status.Searching) {
            listener.message("Recorded this " + type.noun() + ". Searching for its position...");
        }
        synchronize(horizon);
    }

    private void advance() {
        T roll = peek(0);
        cursor.next();
        current = roll;
        preview.removeFirst();
        lowerBound = cursor.index();
        sawOutdatedRoll = false;
        status = Status.Synchronized;
    }

    private void moveTo(RollCursor<T> cursor, T current, Status status) {
        this.cursor = cursor;
        this.current = current;
        this.status = status;
        previewCursor = null;
        preview.clear();
        candidateCount = 0;
        sawOutdatedRoll = false;
        lowerBound = Math.max(lowerBound, cursor.index());
    }

    private void forgetPosition(Status status) {
        cursor = null;
        current = null;
        previewCursor = null;
        preview.clear();
        candidateCount = 0;
        this.status = status;
    }

    /** Finds out why the last observation wasn't what we have expected. */
    private void recover(O observation, int horizon) {
        cancel();
        long expected = cursor.index();
        RollCursor<T> ahead = cursor.copy();
        RollCursor<T> start = type.canBeOutdated() ? RollCursor.atStart(seed, type.sequence(), type.roller()) : null;

        run(search -> {
            List<Candidate<T>> result = new ArrayList<>();
            result.add(findFirst(ahead, observation, expected + GAP_SEARCH_LIMIT, search));
            result.add(start == null ? null : findFirst(start, observation, expected, search));
            return result;
        }, result -> {
            Candidate<T> skipped = result.getFirst();
            Candidate<T> outdated = result.getLast();
            long gap = skipped == null ? Long.MAX_VALUE : skipped.next().index() - 1 - expected;

            if (skipped != null && (gap <= LIKELY_GAP || outdated == null)) {
                observations.clear();
                observations.add(observation);
                moveTo(skipped.next(), skipped.roll(), Status.Verifying);
                listener.message(gap + " " + type.noun() + (gap == 1 ? " was" : "s were") + " skipped, probably because of another player. This was " + type.noun() + " #" + next() + ".");
                listener.onChanged();
            } else if (outdated != null && !sawOutdatedRoll) {
                observations.removeLast();
                sawOutdatedRoll = true;
                listener.message("Ignored this " + type.noun() + ", because it looks like an older one (#" + outdated.next().index() + ").");
            } else {
                listener.message("This is not the " + type.noun() + " that was expected. Searching for the right position...");
                synchronize(horizon);
            }
        });
    }

    private Candidate<T> findFirst(RollCursor<T> cursor, O observation, long end, Search search) {
        while (cursor.index() < end) {
            if (cursor.index() % CANCEL_CHECK_INTERVAL == 0 && search.cancelled) return null;
            T roll = cursor.next();
            if (type.matcher().test(observation, roll)) return new Candidate<>(cursor, roll);
        }
        return null;
    }

    // Synchronization

    /** Searches for all observations in a row. */
    public void synchronize(int horizon) {
        if (seed == null || observations.isEmpty()) return;

        cancel();
        forgetPosition(Status.Searching);
        lastHorizon = horizon;
        listener.onChanged();

        List<O> snapshot = List.copyOf(observations);
        long lowerBound = this.lowerBound;
        RollCursor<T> start = RollCursor.atStart(seed, type.sequence(), type.roller());
        run(search -> scan(start, snapshot, lowerBound, lowerBound + horizon, () -> search.cancelled), result -> finishSynchronization(result, horizon));
    }

    private void finishSynchronization(ScanResult<T> result, int horizon) {
        candidateCount = result.count();
        // Something else has happened between the older observations.
        while (observations.size() > Math.max(1, result.streak())) observations.removeFirst();

        if (result.count() == 0) {
            forgetPosition(Status.Unknown);
            listener.message("Could not find this " + type.noun() + " among the first " + horizon + ". Is the world seed correct?");
        } else if (result.count() > 1) {
            status = Status.Ambiguous;
            listener.message("There are " + result.count() + " possible positions. One more " + type.noun() + " is needed.");
        } else {
            Candidate<T> match = result.candidates().getFirst();
            moveTo(match.next(), match.roll(), result.streak() >= SAFE_STREAK ? Status.Synchronized : Status.Verifying);
            listener.message((status == Status.Synchronized ? "Synchronized. This was " : "Found a possible position. This was probably ") + type.noun() + " #" + next() + ".");
        }
        listener.onChanged();
    }

    /** Finds the positions where the most observations in a row match, counted from the latest one backwards. */
    private ScanResult<T> scan(RollCursor<T> cursor, List<O> observations, long lowerBound, long end, BooleanSupplier cancelled) {
        int size = observations.size();
        // Remembers which observations the last rolls match, one bit for each.
        long[] matches = new long[size];
        List<Candidate<T>> best = new ArrayList<>();
        int bestStreak = 0;
        int count = 0;
        boolean aboveLowerBound = false;

        while (cursor.index() < end) {
            long index = cursor.index();
            if (index % CANCEL_CHECK_INTERVAL == 0 && cancelled.getAsBoolean()) return null;

            T roll = cursor.next();
            long mask = 0;
            for (int i = 0; i < size; i++) {
                if (type.matcher().test(observations.get(i), roll)) mask |= 1L << i;
            }
            matches[(int) (index % size)] = mask;

            if ((mask & 1L << size - 1) != 0) {
                int streak = 1;
                while (streak < size && streak <= index && (matches[(int) ((index - streak) % size)] & 1L << size - 1 - streak) != 0) streak++;

                // Going back to a position that we have already passed is only plausible if there is no other way.
                boolean above = index >= lowerBound;
                if (streak > bestStreak || streak == bestStreak && above && !aboveLowerBound) {
                    best.clear();
                    count = 0;
                    bestStreak = streak;
                    aboveLowerBound = above;
                }
                if (streak == bestStreak && above == aboveLowerBound) {
                    count++;
                    if (best.size() < MAX_SAVED_CANDIDATES) best.add(new Candidate<>(cursor.copy(), roll));
                }
            }

            // Rolls at the start of the sequence are a lot more likely.
            long scanned = index + 1 - lowerBound;
            if (bestStreak == size && (scanned == 1_000 || scanned == 100_000)) break;
        }
        return new ScanResult<>(best, count, bestStreak);
    }

    // Searches

    /**
     * Looks for rolls in the future. The result is only delivered if the position hasn't changed in the meantime.
     *
     * @param horizon how many rolls to look at
     * @param limit   how many results to return at most
     */
    public Search find(Predicate<T> filter, int horizon, int limit, Consumer<List<Hit<T>>> onDone) {
        Search search = new Search();
        RollCursor<T> position = cursor;
        RollCursor<T> ahead = cursor.copy();
        long next = cursor.index();
        EXECUTOR.execute(() -> {
            List<Hit<T>> hits = new ArrayList<>();
            for (int i = 0; i < horizon && hits.size() < limit; i++) {
                if (i % CANCEL_CHECK_INTERVAL == 0 && search.cancelled) return;
                long index = ahead.index();
                T roll = ahead.next();
                if (filter.test(roll)) hits.add(new Hit<>(index, roll));
            }
            mc.execute(() -> {
                if (!search.cancelled && cursor == position && position.index() == next) onDone.accept(hits);
            });
        });
        return search;
    }

    /** Runs the first function in the background and the second one with its result on the main thread, unless it is null. */
    private <R> void run(Function<Search, R> work, Consumer<R> onDone) {
        Search search = new Search();
        synchronization = search;
        EXECUTOR.execute(() -> {
            if (search.cancelled) return;
            R result = work.apply(search);
            if (result != null) mc.execute(() -> {
                if (!search.cancelled) onDone.accept(result);
            });
        });
    }
}
