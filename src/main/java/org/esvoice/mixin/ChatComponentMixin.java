package org.esvoice.mixin;

import net.minecraft.client.gui.components.ChatComponent;
import org.esradial.es.api.EsServices;
import org.esradial.es.api.VoiceSpeakerSink;
import org.esradial.es.client.state.ClientBattlefieldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 仅在独立渲染说话人 HUD（且未进入 Espetro 战术 HUD 接管态）时适度收窄聊天栏高度，
 * 彻底避免与 Espetro {@code TacticalHud} 聊天栏重定位叠加冲突。
 */
@Mixin(ChatComponent.class)
public abstract class ChatComponentMixin {
    private static final double HEIGHT_FACTOR = 0.62D;
    private static final int MIN_HEIGHT = 28;

    @Inject(method = "getHeight()I", at = @At("RETURN"), cancellable = true)
    private void esvoice$shrinkChatHeight(CallbackInfoReturnable<Integer> callback) {
        if (ClientBattlefieldView.phase().isCombatOrDeploying()) {
            return;
        }
        boolean hostTakesOver = EsServices.find(VoiceSpeakerSink.class)
                .map(VoiceSpeakerSink::isTakingOverSpeakerHud)
                .orElse(false);
        if (hostTakesOver) {
            return;
        }
        int original = callback.getReturnValue();
        int shrunk = Math.max(MIN_HEIGHT, (int) Math.round(original * HEIGHT_FACTOR));
        if (shrunk < original) {
            callback.setReturnValue(shrunk);
        }
    }
}
