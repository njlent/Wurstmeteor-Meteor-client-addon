package de.njlent.wurstmeteor.util;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Finds rows of dropped items that look like somebody has dug a tunnel. */
public class DropTrailFinder {
    private static final double MIN_LENGTH = 3;
    // Tunnels are long and narrow. A pile of items in a cave is not.
    private static final double MAX_THICKNESS = 0.75;
    private static final Comparator<Vec3> ORDER = Comparator.<Vec3>comparingDouble(point -> point.x).thenComparingDouble(point -> point.y).thenComparingDouble(point -> point.z);

    private final double maxGap;
    private final int minPoints;
    private final Predicate<BlockPos> passable;

    /**
     * @param maxGap    how far two neighboring items can be apart
     * @param minPoints how many items a trail needs at least
     * @param passable  whether items can move through a block
     */
    public DropTrailFinder(double maxGap, int minPoints, Predicate<BlockPos> passable) {
        this.maxGap = maxGap;
        this.minPoints = minPoints;
        this.passable = passable;
    }

    /** Points closer than half a block are treated as the same one. */
    public static BlockPos quantize(Vec3 point) {
        return new BlockPos((int) Math.round(point.x * 2), (int) Math.round(point.y * 2), (int) Math.round(point.z * 2));
    }

    public List<List<Vec3>> find(List<Vec3> drops) {
        Map<BlockPos, Vec3> unique = new LinkedHashMap<>();
        drops.stream().sorted(ORDER).forEach(point -> unique.putIfAbsent(quantize(point), point));
        List<Vec3> points = List.copyOf(unique.values());
        if (points.size() < minPoints) return List.of();

        List<List<Integer>> neighbors = findNeighbors(points);
        List<List<Vec3>> trails = new ArrayList<>();
        boolean[] visited = new boolean[points.size()];
        for (int i = 0; i < points.size(); i++) {
            if (visited[i]) continue;

            int[] parents = walk(i, neighbors);
            List<Integer> cluster = new ArrayList<>();
            for (int j = 0; j < parents.length; j++) {
                if (parents[j] == Integer.MIN_VALUE) continue;
                visited[j] = true;
                cluster.add(j);
            }

            if (cluster.size() < minPoints || !looksLikeTunnel(cluster, points)) continue;
            List<Vec3> trail = findLongestPath(cluster, points, neighbors);
            if (trail.size() >= minPoints) trails.add(trail);
        }
        return trails;
    }

    private List<List<Integer>> findNeighbors(List<Vec3> points) {
        List<List<Integer>> neighbors = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) neighbors.add(new ArrayList<>());

        for (int i = 0; i < points.size(); i++) {
            // The points are sorted by their x coordinate.
            for (int j = i + 1; j < points.size() && points.get(j).x - points.get(i).x <= maxGap; j++) {
                if (!isConnected(points.get(i), points.get(j))) continue;
                neighbors.get(i).add(j);
                neighbors.get(j).add(i);
            }
        }

        for (int i = 0; i < points.size(); i++) {
            Vec3 point = points.get(i);
            neighbors.get(i).sort(Comparator.comparingDouble(j -> point.distanceToSqr(points.get(j))));
        }
        return neighbors;
    }

    /** Checks that there is a way between two items that doesn't go through walls. */
    private boolean isConnected(Vec3 a, Vec3 b) {
        if (a.distanceTo(b) > maxGap) return false;

        BlockPos start = BlockPos.containing(a);
        BlockPos end = BlockPos.containing(b);
        BlockPos min = BlockPos.min(start, end).offset(-1, -1, -1);
        BlockPos max = BlockPos.max(start, end).offset(1, 1, 1);

        Set<BlockPos> visited = new HashSet<>(Set.of(start));
        List<BlockPos> current = List.of(start);
        for (int steps = Mth.ceil(maxGap); steps >= 0 && !current.isEmpty(); steps--) {
            if (current.contains(end)) return true;

            List<BlockPos> next = new ArrayList<>();
            for (BlockPos pos : current) {
                for (Direction direction : Direction.values()) {
                    BlockPos neighbor = pos.relative(direction);
                    if (isBetween(neighbor, min, max) && (neighbor.equals(end) || passable.test(neighbor)) && visited.add(neighbor)) next.add(neighbor);
                }
            }
            current = next;
        }
        return false;
    }

    private static boolean isBetween(BlockPos pos, BlockPos min, BlockPos max) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY() && pos.getY() <= max.getY() && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }

    private static boolean looksLikeTunnel(List<Integer> cluster, List<Vec3> points) {
        double[] spans = new double[3];
        for (Direction.Axis axis : Direction.Axis.values()) {
            double min = cluster.stream().mapToDouble(i -> points.get(i).get(axis)).min().orElseThrow();
            double max = cluster.stream().mapToDouble(i -> points.get(i).get(axis)).max().orElseThrow();
            spans[axis.ordinal()] = max - min;
        }
        Arrays.sort(spans);
        return spans[2] >= MIN_LENGTH && spans[0] <= spans[2] * MAX_THICKNESS;
    }

    /** Walks to the farthest end of the cluster, and from there to the opposite one. */
    private static List<Vec3> findLongestPath(List<Integer> cluster, List<Vec3> points, List<List<Integer>> neighbors) {
        int start = cluster.stream().filter(i -> neighbors.get(i).size() == 1).findFirst().orElse(cluster.getFirst());
        int firstEnd = findFarthest(start, cluster, points);
        int[] parents = walk(firstEnd, neighbors);
        int secondEnd = findFarthest(firstEnd, cluster, points);

        List<Vec3> path = new ArrayList<>();
        for (int i = secondEnd; i != -1; i = parents[i]) path.add(points.get(i));
        return path;
    }

    private static int findFarthest(int start, List<Integer> cluster, List<Vec3> points) {
        return cluster.stream().max(Comparator.comparingDouble(i -> points.get(start).distanceToSqr(points.get(i)))).orElse(start);
    }

    /** Returns the previous point on the way from the start to each point, -1 for the start and MIN_VALUE for unreachable points. */
    private static int[] walk(int start, List<List<Integer>> neighbors) {
        int[] parents = new int[neighbors.size()];
        Arrays.fill(parents, Integer.MIN_VALUE);
        parents[start] = -1;

        Deque<Integer> queue = new ArrayDeque<>(List.of(start));
        while (!queue.isEmpty()) {
            int current = queue.removeFirst();
            for (int neighbor : neighbors.get(current)) {
                if (parents[neighbor] != Integer.MIN_VALUE) continue;
                parents[neighbor] = current;
                queue.addLast(neighbor);
            }
        }
        return parents;
    }
}
