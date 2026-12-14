package org.esvoice;

import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.esradial.es.api.event.EsBattlefieldEvent;
import org.esvoice.network.EsvoiceNetwork;
import org.esvoice.voice.VoiceChannelRouter;
import org.slf4j.Logger;

/**
 * EsVoice 模组主入口：负责注册安全语音网络通道与线程安全路由快照生命周期。
 */
@Mod(Esvoice.MODID)
public class Esvoice {
    public static final String MODID = "esvoice";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Esvoice() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        modEventBus.addListener(this::commonSetup);
        MinecraftForge.EVENT_BUS.register(this);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(EsvoiceNetwork::register);
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = event.getServer();
        if (server != null) {
            VoiceChannelRouter.refreshSnapshots(server);
        }
    }

    @SubscribeEvent
    public void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        VoiceChannelRouter.clearPlayer(event.getEntity().getUUID());
        EsvoiceNetwork.clearPlayerRateLimits(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public void onBattlefieldCleared(EsBattlefieldEvent.Cleared event) {
        VoiceChannelRouter.clearAll();
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        VoiceChannelRouter.clearAll();
        EsvoiceNetwork.clearAllRateLimits();
    }
}
