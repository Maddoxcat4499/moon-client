package moon;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.VertexRendering;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShapes;
import org.joml.Matrix4f;

import java.util.List;
import java.util.Map;

/**
 * Draws a see-through hologram of the whole schematic over the build site, like Litematica's preview,
 * plus a highlight on the next block and a red trail showing where the builder is walking to.
 * This is the one part of the mod that most depends on this version's newer rendering system, so it's
 * the most likely spot to need a follow-up fix if it doesn't show up right.
 */
public final class GhostRenderer {
    private static final int FILL = 0x4650AAFF;   // translucent blue, like Litematica's "to place" blocks
    private static final int NEXT = 0xFFFFE066;   // bright outline on the very next block
    private static final int TRAIL = 0xFFFF4040;  // red path line

    public GhostRenderer(Builder builder) {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> render(builder, context));
    }

    private void render(Builder builder, WorldRenderContext context) {
        if (builder.schematic == null || builder.origin == null) return;
        VertexConsumerProvider consumers = context.consumers();
        if (consumers == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;

        Vec3d cam = context.camera().getPos();
        MatrixStack matrices = context.matrixStack();
        matrices.push();
        matrices.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f matrix = matrices.peek().getPositionMatrix();

        Map<BlockPos, BlockState> pending = builder.pendingView();
        VertexConsumer fill = consumers.getBuffer(RenderLayers.debugFilledBox());
        int shown = 0;
        for (BlockPos p : pending.keySet()) {
            if (shown >= 4000) break;
            double dx = p.getX() + 0.5 - mc.player.getX();
            double dy = p.getY() + 0.5 - mc.player.getY();
            double dz = p.getZ() + 0.5 - mc.player.getZ();
            if (dx * dx + dy * dy + dz * dz > 70 * 70) continue;
            box(fill, matrix, p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 1, p.getZ() + 1, FILL);
            shown++;
        }

        BlockPos next = builder.nextTarget();
        if (next != null) {
            VertexRendering.drawOutline(matrices, consumers.getBuffer(RenderLayers.lines()), VoxelShapes.fullCube(),
                    next.getX(), next.getY(), next.getZ(), NEXT, 3.0f);
        }

        List<PathFinder.Node> path = builder.pathView();
        if (!path.isEmpty()) {
            VertexConsumer line = consumers.getBuffer(RenderLayers.lines());
            double px = mc.player.getX(), py = mc.player.getY() + 0.1, pz = mc.player.getZ();
            for (PathFinder.Node n : path) {
                double nx = n.x() + 0.5, ny = n.y() + 0.1, nz = n.z() + 0.5;
                segment(line, matrix, px, py, pz, nx, ny, nz, TRAIL);
                arrow(line, matrix, px, py, pz, nx, ny, nz, TRAIL);
                px = nx; py = ny; pz = nz;
            }
        }

        matrices.pop();
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, double x, double y, double z, int argb) {
        float a = ((argb >>> 24) & 0xFF) / 255f, r = ((argb >> 16) & 0xFF) / 255f,
                g = ((argb >> 8) & 0xFF) / 255f, b = (argb & 0xFF) / 255f;
        vc.vertex(m, (float) x, (float) y, (float) z).color(r, g, b, a);
    }

    private static void segment(VertexConsumer vc, Matrix4f m, double x0, double y0, double z0,
                                double x1, double y1, double z1, int color) {
        vertex(vc, m, x0, y0, z0, color);
        vertex(vc, m, x1, y1, z1, color);
    }

    /** A small chevron partway along the segment, pointing from (x0,y0,z0) toward (x1,y1,z1). */
    private static void arrow(VertexConsumer vc, Matrix4f m, double x0, double y0, double z0,
                              double x1, double y1, double z1, int color) {
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 0.6) return;
        dx /= len; dy /= len; dz /= len;
        // a side vector roughly perpendicular to the direction, on the horizontal plane
        double sx = -dz, sz = dx;
        double mx = (x0 + x1) / 2, my = (y0 + y1) / 2, mz = (z0 + z1) / 2;
        double back = 0.22;
        segment(vc, m, mx, my, mz, mx - dx * back + sx * back, my - dy * back, mz - dz * back + sz * back, color);
        segment(vc, m, mx, my, mz, mx - dx * back - sx * back, my - dy * back, mz - dz * back - sz * back, color);
    }

    private static void box(VertexConsumer vc, Matrix4f m, double x0, double y0, double z0,
                            double x1, double y1, double z1, int color) {
        // Six faces, each wound counter-clockwise as seen from outside the box.
        quad(vc, m, color, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1); // south
        quad(vc, m, color, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0); // north
        quad(vc, m, color, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0); // west
        quad(vc, m, color, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1); // east
        quad(vc, m, color, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0); // up
        quad(vc, m, color, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1); // down
    }

    private static void quad(VertexConsumer vc, Matrix4f m, int color, double... v) {
        for (int i = 0; i < 4; i++) vertex(vc, m, v[i * 3], v[i * 3 + 1], v[i * 3 + 2], color);
    }
}
