package org.esvoice.network;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.esradial.es.net.SlidingWindowRateLimiter;
import org.esradial.es.network.EsNetworkChannel;
import org.esvoice.Esvoice;
import org.esvoice.client.RadioTransmitController;
import org.esvoice.client.VoiceSpeakerHud;
import org.esvoice.voice.VoiceChannel;
import org.esvoice.voice.VoiceChannelRouter;

import java.util.UUID;

/**
 * EsVoice 安全网络通道（基于 EsRadial 强方向约束与每玩家滑动窗口限流）。
 */
public final class EsvoiceNetwork {
    private static final String PROTOCOL = "5";
    private static final EsNetworkChannel CHANNEL = new EsNetworkChannel(
            ResourceLocation.fromNamespaceAndPath(Esvoice.MODID, "main"), PROTOCOL);
    private static boolean registered;

    private EsvoiceNetwork() { }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        CHANNEL.registerC2S(
                VoiceModePacket.class,
                VoiceModePacket::encode,
                VoiceModePacket::decode,
                (packet, sender) -> {
                    VoiceChannel granted = VoiceChannelRouter.setRequestedChannel(sender, packet.getChannel());
                    acknowledgeMode(sender, new VoiceModeAckPacket(granted));
                },
                new SlidingWindowRateLimiter(1_000L, 20)
        );
        CHANNEL.registerS2C(
                VoiceModeAckPacket.class,
                VoiceModeAckPacket::encode,
                VoiceModeAckPacket::decode,
                () -> packet -> RadioTransmitController.confirm(packet.getChannel())
        );
        CHANNEL.registerS2C(
                VoiceSpeakingPacket.class,
                VoiceSpeakingPacket::encode,
                VoiceSpeakingPacket::decode,
                () -> packet -> VoiceSpeakerHud.onSpeaking(
                        packet.getSpeakerId(), packet.getSpeakerName(), packet.getChannel())
        );
    }

    public static void sendMode(VoiceModePacket packet) {
        CHANNEL.sendToServer(packet);
    }

    public static void sendSpeaking(ServerPlayer player, VoiceSpeakingPacket packet) {
        CHANNEL.sendToPlayer(player, packet);
    }

    public static void acknowledgeMode(ServerPlayer player, VoiceModeAckPacket packet) {
        CHANNEL.sendToPlayer(player, packet);
    }

    public static void clearPlayerRateLimits(UUID playerId) {
        CHANNEL.clearPlayerRateLimits(playerId);
    }

    public static void clearAllRateLimits() {
        CHANNEL.clearAllRateLimits();
    }
}
