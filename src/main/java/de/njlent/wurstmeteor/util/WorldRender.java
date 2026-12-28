package de.njlent.wurstmeteor.util;

import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Drawing helpers that Meteor doesn't have. */
public final class WorldRender {
    private static final long FLASH_PERIOD_MS = 1200;
    private static final double FLASH_MIN_ALPHA = 0.2;
    private static final double LABEL_PADDING = 4;
    private static final Color LABEL_BACKGROUND = new Color(0, 0, 0, 144);

    public record Line(String text, Color color) {
    }

    private WorldRender() {
    }

    /** Lets a color fade in and out. */
    public static Color flash(Color color) {
        double cycle = System.currentTimeMillis() % FLASH_PERIOD_MS / (double) FLASH_PERIOD_MS;
        double pulse = 0.5 - 0.5 * Math.cos(cycle * Math.PI * 2);
        return new Color(color).a((int) (color.a * (FLASH_MIN_ALPHA + (1 - FLASH_MIN_ALPHA) * pulse)));
    }

    public static void tracer(Render3DEvent event, Vec3 target, Color color) {
        if (RenderUtils.center == null) return;
        event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z, target.x, target.y, target.z, color);
    }

    public static void tracer(Render3DEvent event, Vec3 target, double width, Color color) {
        if (RenderUtils.center != null) line(event, RenderUtils.center, target, width, color);
    }

    /** Draws a line with a width in pixels. Meteor's own lines always have the same width. */
    public static void line(Render3DEvent event, Vec3 from, Vec3 to, double width, Color color) {
        if (width <= 1) {
            event.renderer.line(from.x, from.y, from.z, to.x, to.y, to.z, color);
            return;
        }

        Vec3 camera = mc.gameRenderer.mainCamera().position();
        Vec3 direction = to.subtract(from);
        Vec3 sideways = direction.cross(from.lerp(to, 0.5).subtract(camera));
        if (sideways.lengthSqr() < 1.0E-12) return;

        // Size of a pixel at a distance of one block.
        double pixel = 2 / (RenderUtils.projection.m11() * mc.getWindow().getHeight());
        Vec3 unit = sideways.normalize().scale(width / 2 * pixel);
        Vec3 a = unit.scale(from.distanceTo(camera));
        Vec3 b = unit.scale(to.distanceTo(camera));
        event.renderer.quad(
            from.x - a.x, from.y - a.y, from.z - a.z,
            from.x + a.x, from.y + a.y, from.z + a.z,
            to.x + b.x, to.y + b.y, to.z + b.z,
            to.x - b.x, to.y - b.y, to.z - b.z,
            color
        );
    }

    /** Draws lines of text above a position, the last one closest to it. */
    public static void label(Render2DEvent event, Vec3 pos, double scale, List<Line> lines) {
        Vector3d screenPos = new Vector3d(pos.x, pos.y, pos.z);
        if (lines.isEmpty() || !NametagUtils.to2D(screenPos, scale)) return;

        TextRenderer renderer = TextRenderer.get();
        NametagUtils.begin(screenPos, event.graphics);

        double width = 0;
        for (Line line : lines) width = Math.max(width, renderer.getWidth(line.text(), true));
        double lineHeight = renderer.getHeight(true);
        double y = -lineHeight * lines.size();
        Renderer2D.COLOR.begin();
        Renderer2D.COLOR.quad(-width / 2 - LABEL_PADDING, y - LABEL_PADDING, width + LABEL_PADDING * 2, lineHeight * lines.size() + LABEL_PADDING * 2, LABEL_BACKGROUND);
        Renderer2D.COLOR.render();

        renderer.begin(event.graphics, 1.0, false, true);
        for (Line line : lines) {
            renderer.render(line.text(), -renderer.getWidth(line.text(), true) / 2, y, line.color(), true);
            y += lineHeight;
        }
        renderer.end();
        NametagUtils.end(event.graphics);
    }
}
