package org.esvoice.client;

import de.maxhenkel.voicechat.api.events.NameTagIconRenderEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.Team;
import org.esradial.es.client.state.ClientBattlefieldView;
import org.esradial.es.model.TeamSide;

import java.util.UUID;

/**
 * 客户端名牌语音图标过滤：基于 EsRadial 共享状态视图隔离敌对阵营名牌语音指示器。
 */
public final class VoiceNameTagIconFilter {
    private VoiceNameTagIconFilter() { }

    public static void onNameTagIconRender(NameTagIconRenderEvent event) {
        if (!shouldRenderForLocalPlayer(event.getEntityId())) {
            event.cancel();
        }
    }

    private static boolean shouldRenderForLocalPlayer(UUID targetId) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return false;
        }
        Player target = minecraft.level.getPlayerByUUID(targetId);
        if (target == null) {
            return false;
        }
        if (target == minecraft.player || target.getUUID().equals(minecraft.player.getUUID())) {
            return true;
        }
        // 大厅阶段全员可见，避免依赖硬编码维度
        if (ClientBattlefieldView.phase().isLobbyLike() || Level.OVERWORLD.equals(minecraft.level.dimension())) {
            return true;
        }
        return isSameTeam(minecraft.player, target);
    }

    private static boolean isSameTeam(Player localPlayer, Player targetPlayer) {
        TeamSide localSb = parseScoreboardTeam(localPlayer.getTeam());
        TeamSide targetSb = parseScoreboardTeam(targetPlayer.getTeam());
        if (localSb != null) {
            return localSb == targetSb;
        }
        TeamSide localView = ClientBattlefieldView.localTeam();
        return localView != null && localView == targetSb;
    }

    private static TeamSide parseScoreboardTeam(Team team) {
        return team == null ? null : TeamSide.parseNullable(team.getName());
    }
}
