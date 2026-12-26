package moon;

import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/** One window, one tab: the schematic autobuilder under a winter night sky. */
public final class MoonScreen extends Screen {
    private static final int W = 380, H = 230;
    private static final int NIGHT = 0xF20B1024, PANEL = 0xFF141B36, LINE = 0xFF2A3561;
    private static final int MOON = 0xFFFFE9B0, SNOW = 0xFFF4F7FF, DIM = 0xFF8D99C4;
    private static final int RED = 0xFFC8404F, GREEN = 0xFF2F8F66;

    private final Builder builder;
    private final List<Path> files = new ArrayList<>();
    private final float[][] flakes = new float[60][3];
    private int fileScroll, materialScroll;
    private long opened;

    public MoonScreen(Builder builder) {
        super(Text.literal("Moon Client"));
        this.builder = builder;
        Random random = new Random(25);
        for (float[] f : flakes) {
            f[0] = random.nextFloat();
            f[1] = random.nextFloat();
            f[2] = 0.3f + random.nextFloat();
        }
    }

    private Path folder() {
        return client.runDirectory.toPath().resolve("schematics");
    }

    @Override
    protected void init() {
        opened = System.currentTimeMillis();
        files.clear();
        try {
            Files.createDirectories(folder());
            try (Stream<Path> found = Files.walk(folder(), 3)) {
                found.filter(p -> p.toString().endsWith(".litematic")).sorted().forEach(files::add);
            }
        } catch (IOException e) {
            builder.status = "Can't read the schematics folder";
        }
    }

    @Override
    public boolean shouldPause() { return false; }

    private int left() { return (width - W) / 2; }
    private int top() { return (height - H) / 2; }

    @Override
    public void render(DrawContext g, int mouseX, int mouseY, float delta) {
        int x = left(), y = top();
        float time = (System.currentTimeMillis() - opened) / 1000f;

        g.fill(x - 1, y - 1, x + W + 1, y + H + 1, LINE);
        g.fillGradient(x, y, x + W, y + H, NIGHT, 0xF21A2147);

        for (float[] f : flakes) {
            int fx = x + 2 + (int) ((f[0] * (W - 6) + Math.sin(time + f[1] * 12) * 3 + W) % (W - 4));
            int fy = y + 2 + (int) ((f[1] * H + time * 9 * f[2]) % (H - 4));
            g.fill(fx, fy, fx + 1, fy + 1, 0x66FFFFFF);
        }

        // header with crescent moon and a string of lights
        disc(g, x + 18, y + 16, 9, MOON);
        disc(g, x + 23, y + 13, 8, 0xFF0E1430);
        g.drawTextWithShadow(textRenderer, "MOON CLIENT", x + 34, y + 8, SNOW);
        g.drawTextWithShadow(textRenderer, "Schematic Autobuilder", x + 34, y + 19, MOON);
        int[] bulbs = {0xFFE5525F, 0xFF4CC38A, 0xFFFFD166, 0xFF62A8FF};
        for (int i = 0; i < 17; i++) {
            int bx = x + 170 + i * 12;
            int by = y + 7 + (i % 4 == 1 || i % 4 == 2 ? 3 : 0);
            int color = bulbs[i % 4];
            if (((int) (time * 2) + i) % 3 == 0) color = (color & 0x00FFFFFF) | 0x66000000;
            g.fill(bx, by, bx + 3, by + 4, color);
        }
        g.fill(x + 8, y + 31, x + W - 8, y + 32, LINE);

        // schematic list
        panel(g, x + 8, y + 38, 180, 132, "SCHEMATICS");
        if (files.isEmpty()) {
            g.drawTextWithShadow(textRenderer, "Drop .litematic files in", x + 14, y + 56, DIM);
            g.drawTextWithShadow(textRenderer, ".minecraft/schematics", x + 14, y + 67, DIM);
        }
        for (int row = 0; row < 8 && row + fileScroll < files.size(); row++) {
            String name = folder().relativize(files.get(row + fileScroll)).toString().replace(".litematic", "");
            int ry = y + 52 + row * 14;
            boolean selected = builder.schematic != null
                    && builder.schematic.name.equals(files.get(row + fileScroll).getFileName().toString());
            if (selected || inside(mouseX, mouseY, x + 10, ry, 176, 14)) {
                g.fill(x + 10, ry, x + 186, ry + 14, selected ? 0x55FFE9B0 : 0x22FFFFFF);
            }
            g.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(name, 168), x + 14, ry + 3, SNOW);
        }

        // materials
        panel(g, x + 194, y + 38, 178, 132, "BLOCKS NEEDED");
        List<Map.Entry<Item, Integer>> materials = builder.materials();
        materialScroll = Math.max(0, Math.min(materialScroll, materials.size() - 6));
        for (int row = 0; row < 6 && row + materialScroll < materials.size(); row++) {
            Map.Entry<Item, Integer> entry = materials.get(row + materialScroll);
            ItemStack stack = new ItemStack(entry.getKey());
            int ry = y + 52 + row * 19;
            g.drawItem(stack, x + 199, ry);
            g.drawTextWithShadow(textRenderer,
                    textRenderer.trimToWidth(stack.getName().getString(), 112), x + 219, ry + 4, SNOW);
            String count = "x" + entry.getValue();
            g.drawTextWithShadow(textRenderer, count, x + 367 - textRenderer.getWidth(count), ry + 4, MOON);
        }

        // progress
        g.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(builder.status, 300), x + 8, y + 176, SNOW);
        String percent = (int) (builder.progress() * 100) + "%";
        g.drawTextWithShadow(textRenderer, percent, x + W - 8 - textRenderer.getWidth(percent), y + 176, MOON);
        g.fill(x + 8, y + 188, x + W - 8, y + 192, PANEL);
        g.fill(x + 8, y + 188, x + 8 + (int) ((W - 16) * builder.progress()), y + 192, MOON);

        button(g, mouseX, mouseY, 0, builder.running ? "Pause" : "Start", builder.running ? RED : GREEN);
        button(g, mouseX, mouseY, 1, "Move here", LINE);
        button(g, mouseX, mouseY, 2, "Get blocks", LINE);
        button(g, mouseX, mouseY, 3, builder.human.style.label, LINE);
    }

    private void panel(DrawContext g, int x, int y, int w, int h, String title) {
        g.fill(x, y, x + w, y + h, 0xD0141B36);
        g.fill(x, y, x + w, y + 1, MOON);
        g.drawTextWithShadow(textRenderer, title, x + 6, y + 4, DIM);
    }

    private void disc(DrawContext g, int cx, int cy, int r, int color) {
        for (int dy = -r; dy <= r; dy++) {
            int half = (int) Math.sqrt(r * r - dy * dy);
            g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    private void button(DrawContext g, int mouseX, int mouseY, int index, String label, int color) {
        int bx = left() + 8 + index * 92, by = top() + 200;
        g.fill(bx, by, bx + 88, by + 22, color);
        if (inside(mouseX, mouseY, bx, by, 88, 22)) g.fill(bx, by, bx + 88, by + 22, 0x33FFFFFF);
        g.drawCenteredTextWithShadow(textRenderer, label, bx + 44, by + 7, SNOW);
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0) return false;
        double mx = click.x(), my = click.y();
        int x = left(), y = top();
        for (int row = 0; row < 8 && row + fileScroll < files.size(); row++) {
            if (inside(mx, my, x + 10, y + 52 + row * 14, 176, 14)) {
                try {
                    builder.load(Schematic.load(files.get(row + fileScroll)));
                    materialScroll = 0;
                } catch (Exception e) {
                    builder.status = "Couldn't load: " + e.getMessage();
                }
                return true;
            }
        }
        for (int i = 0; i < 4; i++) {
            if (!inside(mx, my, x + 8 + i * 92, y + 200, 88, 22)) continue;
            switch (i) {
                case 0 -> {
                    builder.toggle();
                    if (builder.running) close();
                }
                case 1 -> builder.setOriginHere();
                case 2 -> builder.giveCreativeBlocks();
                default -> {
                    Humanizer.Style[] styles = Humanizer.Style.values();
                    builder.human.style = styles[(builder.human.style.ordinal() + 1) % styles.length];
                }
            }
            return true;
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        int step = vertical > 0 ? -1 : 1;
        if (mouseX < left() + 191) fileScroll = Math.max(0, Math.min(fileScroll + step, files.size() - 8));
        else materialScroll += step;
        return true;
    }
}
