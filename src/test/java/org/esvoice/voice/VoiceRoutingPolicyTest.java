package org.esvoice.voice;

import org.esradial.es.model.TeamSide;
import org.esvoice.voice.VoiceRoutingPolicy.PlayerRouteSnapshot;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 战术语音频道权限、隔离与 HUD 节流单元测试。
 */
final class VoiceRoutingPolicyTest {

    @Test
    void squadAndCommandChannelPermissionsEnforcedStrictly() {
        var loneWolf = new PlayerRouteSnapshot(UUID.randomUUID(), "A", TeamSide.ATTACK, -1, false, false, false);
        var squadMember = new PlayerRouteSnapshot(UUID.randomUUID(), "B", TeamSide.ATTACK, 1, false, false, false);
        var squadLeader = new PlayerRouteSnapshot(UUID.randomUUID(), "C", TeamSide.ATTACK, 1, true, false, false);
        var enemyLeader = new PlayerRouteSnapshot(UUID.randomUUID(), "D", TeamSide.DEFEND, 1, true, false, false);

        assertFalse(VoiceRoutingPolicy.canUseChannel(loneWolf, VoiceChannel.SQUAD));
        assertTrue(VoiceRoutingPolicy.canUseChannel(squadMember, VoiceChannel.SQUAD));
        assertFalse(VoiceRoutingPolicy.canUseChannel(squadMember, VoiceChannel.COMMAND));
        assertTrue(VoiceRoutingPolicy.canUseChannel(squadLeader, VoiceChannel.COMMAND));

        // 班组频道仅同阵营同小队可见
        assertTrue(VoiceRoutingPolicy.canReceiveRadio(squadMember, squadLeader, VoiceChannel.SQUAD));
        assertFalse(VoiceRoutingPolicy.canReceiveRadio(squadMember, enemyLeader, VoiceChannel.SQUAD));
        assertFalse(VoiceRoutingPolicy.canReceiveRadio(squadMember, squadMember, VoiceChannel.SQUAD));

        // 指挥频道仅同阵营具备指挥权限者互听
        var allyCommander = new PlayerRouteSnapshot(UUID.randomUUID(), "E", TeamSide.ATTACK, 2, true, false, false);
        assertTrue(VoiceRoutingPolicy.canReceiveRadio(squadLeader, allyCommander, VoiceChannel.COMMAND));
        assertFalse(VoiceRoutingPolicy.canReceiveRadio(squadLeader, squadMember, VoiceChannel.COMMAND));
        assertFalse(VoiceRoutingPolicy.canReceiveRadio(squadLeader, enemyLeader, VoiceChannel.COMMAND));
    }

    @Test
    void proximityVoiceIsolatesEnemyInBattleButAllowsAllInHub() {
        var atk = new PlayerRouteSnapshot(UUID.randomUUID(), "A", TeamSide.ATTACK, 1, false, false, false);
        var def = new PlayerRouteSnapshot(UUID.randomUUID(), "B", TeamSide.DEFEND, 1, false, false, false);
        var atkHub = new PlayerRouteSnapshot(UUID.randomUUID(), "C", TeamSide.ATTACK, -1, false, true, false);
        var unassigned = new PlayerRouteSnapshot(UUID.randomUUID(), "D", null, -1, false, false, false);

        assertFalse(VoiceRoutingPolicy.canHearProximity(atk, def));
        assertTrue(VoiceRoutingPolicy.canHearProximity(atkHub, def));
        assertTrue(VoiceRoutingPolicy.canHearProximity(atk, unassigned));
    }

    @Test
    void speakerHudThrottleEmitsNewBurstRefreshAndSuppressesWithinWindow() {
        var state = new VoiceChannelRouter.ListenerHudState();
        assertEquals(VoiceChannelRouter.HudNotification.NEW_BURST, state.notificationFor(VoiceChannel.SQUAD, 1_000L));
        // 600ms 内静默去重
        assertEquals(VoiceChannelRouter.HudNotification.NONE, state.notificationFor(VoiceChannel.SQUAD, 1_300L));
        // 超过 600ms 但未超 1300ms -> 刷新（不重传名字）
        assertEquals(VoiceChannelRouter.HudNotification.REFRESH, state.notificationFor(VoiceChannel.SQUAD, 1_700L));
        // 静默超 1300ms -> 新一轮发言（带名字）
        assertEquals(VoiceChannelRouter.HudNotification.NEW_BURST, state.notificationFor(VoiceChannel.SQUAD, 3_200L));
    }
}
