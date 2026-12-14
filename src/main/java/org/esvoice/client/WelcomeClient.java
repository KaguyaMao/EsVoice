package org.esvoice.client;

import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Mod.EventBusSubscriber(modid = "esvoice", value = Dist.CLIENT)
public final class WelcomeClient {
    private static boolean shown;
    private static Path preference() {
        return FMLPaths.CONFIGDIR.get().resolve("esvoice-welcome-v1.done");
    }
    static void finish(boolean hide) throws IOException {
        if (hide) Files.write(preference(), new byte[0]);
        else Files.deleteIfExists(preference());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void opening(ScreenEvent.Opening event) {
        if (shown || !(event.getNewScreen() instanceof TitleScreen title)) return;
        shown = true;
        if (!Files.exists(preference())) event.setNewScreen(new EsvoiceTutorialScreen(title, false));
    }
}
