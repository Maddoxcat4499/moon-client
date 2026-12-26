package moon;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public final class MoonClient implements ClientModInitializer {
    public static final Builder builder = new Builder();

    @Override
    public void onInitializeClient() {
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("moonclient", "main"));
        KeyBinding menu = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.moonclient.menu", GLFW.GLFW_KEY_RIGHT_SHIFT, category));

        new GhostRenderer(builder);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menu.wasPressed()) {
                if (client.currentScreen == null) client.setScreen(new MoonScreen(builder));
            }
            builder.tick();
        });

        HudRenderCallback.EVENT.register((drawContext, tickCounter) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.currentScreen != null || builder.schematic == null || mc.options.hudHidden) return;
            int x = 8, y = 8, w = 150;
            drawContext.fill(x, y, x + w, y + 28, 0x90101830);
            drawContext.drawTextWithShadow(mc.textRenderer, "Moon Client", x + 5, y + 3, 0xFFFFE066);
            String line = (builder.running ? "Building" : "Paused") + " - " + (int) (builder.progress() * 100) + "%";
            drawContext.drawTextWithShadow(mc.textRenderer, line, x + 5, y + 14, 0xFFFFFFFF);
            drawContext.fill(x + 4, y + 25, x + w - 4, y + 27, 0x80000000);
            drawContext.fill(x + 4, y + 25, x + 4 + (int) ((w - 8) * builder.progress()), y + 27, 0xFFFFE066);
        });
    }
}
