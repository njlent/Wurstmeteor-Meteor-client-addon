package de.njlent.wurstmeteor.modules.world.rolls;

import com.mojang.serialization.JavaOps;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomSequence;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;

import java.util.function.Function;

/** A position in one of the random sequences that the server uses for loot and trades. */
final class RollCursor<T> {
    private final XoroshiroRandomSource random;
    private final Function<RandomSource, T> roller;
    private long index;

    private RollCursor(XoroshiroRandomSource random, Function<RandomSource, T> roller, long index) {
        this.random = random;
        this.roller = roller;
        this.index = index;
    }

    static <T> RollCursor<T> atStart(long seed, Identifier sequence, Function<RandomSource, T> roller) {
        return new RollCursor<>((XoroshiroRandomSource) new RandomSequence(seed, sequence).random(), roller, 0);
    }

    /** The number of the roll that {@link #next()} returns. */
    long index() {
        return index;
    }

    T next() {
        index++;
        return roller.apply(random);
    }

    RollCursor<T> copy() {
        XoroshiroRandomSource copy = XoroshiroRandomSource.CODEC.encodeStart(JavaOps.INSTANCE, random)
            .flatMap(state -> XoroshiroRandomSource.CODEC.parse(JavaOps.INSTANCE, state))
            .getOrThrow();
        return new RollCursor<>(copy, roller, index);
    }
}
