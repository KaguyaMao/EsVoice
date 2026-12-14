package org.esvoice.client;

import net.minecraft.network.chat.Component;
import org.esradial.es.client.ui.EsToastOverlay;

/**
 * 语音连接状态变更通知（基于 EsRadial 内置 {@link EsToastOverlay}，彻底脱离 AuraTip 依赖）。
 */
public final class EsvoiceAuraTipNotifications {
    private static Boolean lastVoiceConnected;

    private EsvoiceAuraTipNotifications() { }

    public static void update(boolean inGame, boolean voiceConnected) {
        if (!inGame) {
            lastVoiceConnected = null;
            return;
        }
        if (lastVoiceConnected == null) {
            lastVoiceConnected = voiceConnected;
            return;
        }
        if (lastVoiceConnected == voiceConnected) {
            return;
        }
        lastVoiceConnected = voiceConnected;
        String msg = Component.translatable(voiceConnected
                ? "notification.esvoice.connected"
                : "notification.esvoice.disconnected").getString();
        EsToastOverlay.push(
                "战术语音",
                msg,
                voiceConnected ? EsToastOverlay.Level.SUCCESS : EsToastOverlay.Level.ERROR,
                2_600L
        );
    }
}
