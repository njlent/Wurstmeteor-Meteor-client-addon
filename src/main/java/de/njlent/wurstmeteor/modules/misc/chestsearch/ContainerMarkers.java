package de.njlent.wurstmeteor.modules.misc.chestsearch;

import de.njlent.wurstmeteor.util.WorldRender;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Draws everything about saved containers in the world. */
public final class ContainerMarkers {
    /** Keeps the boxes from flickering with the block. */
    private static final double MARGIN = 0.002;

    private ContainerMarkers() {
    }

    private static void forEach(Consumer<SavedContainer> action) {
        String dimension = ContainerStorage.currentDimension();
        for (SavedContainer container : ContainerStorage.get().containers()) {
            if (container.dimension.equals(dimension)) action.accept(container);
        }
    }

    public static void renderHighlights(Render3DEvent event, Color fill, Color line) {
        forEach(container -> {
            if (container.isHighlighted()) box(event, container.box(), fill, line, ShapeMode.Both);
        });
    }

    public static void renderWaypoints(Render3DEvent event, Color color, boolean tracers) {
        forEach(container -> {
            if (!container.hasWaypoint()) return;
            box(event, container.box(), color, color, ShapeMode.Lines);
            if (tracers) WorldRender.tracer(event, container.center(), color);
        });
    }

    public static void renderWaypointLabels(Render2DEvent event, Color color, double scale) {
        forEach(container -> {
            if (!container.hasWaypoint()) return;
            Vec3 center = container.center();
            String distance = Math.round(center.distanceTo(mc.player.position())) + " m";
            WorldRender.label(event, new Vec3(center.x, container.max.getY() + 1.4, center.z), scale, List.of(
                new WorldRender.Line(container.displayName(), color),
                new WorldRender.Line(distance, Color.WHITE)
            ));
        });
    }

    /** Marks everything that was already opened, with a cross on each side or with a box. */
    public static void renderOpened(Render3DEvent event, Color color, boolean crosses) {
        Color fill = new Color(color).a(color.a / 5);
        forEach(container -> {
            if (!isVisible(container)) return;
            if (crosses) cross(event, container.box().inflate(MARGIN), color);
            else box(event, container.box(), fill, color, ShapeMode.Both);
        });
    }

    private static boolean isVisible(SavedContainer container) {
        return container.kind() != SavedContainer.Kind.EnderChest && ContainerStorage.isLoaded(container.pos) && container.matches(mc.level.getBlockState(container.pos));
    }

    private static void box(Render3DEvent event, AABB box, Color fill, Color line, ShapeMode mode) {
        event.renderer.box(box.inflate(MARGIN), fill, line, mode, 0);
    }

    private static void cross(Render3DEvent event, AABB box, Color color) {
        Vec3 center = box.getCenter();
        for (Direction side : Direction.values()) {
            Vec3 face = center.add(toEdge(box, side));
            for (Direction direction : Direction.values()) {
                if (direction.getAxis() == side.getAxis() || direction.getAxisDirection() != Direction.AxisDirection.POSITIVE) continue;
                Vec3 half = toEdge(box, direction);
                Vec3 from = face.subtract(half);
                Vec3 to = face.add(half);
                event.renderer.line(from.x, from.y, from.z, to.x, to.y, to.z, color);
            }
        }
    }

    private static Vec3 toEdge(AABB box, Direction direction) {
        return new Vec3(direction.getStepX() * box.getXsize() / 2, direction.getStepY() * box.getYsize() / 2, direction.getStepZ() * box.getZsize() / 2);
    }
}
