package org.esvoice.voice;

import org.esradial.es.model.TeamSide;

import javax.annotation.Nullable;
import java.util.Objects;
import java.util.UUID;

/**
 * 纯 Java 战术语音路由与权限决策策略（不可变快照驱动，线程安全且可独立单测）。
 */
public final class VoiceRoutingPolicy {
    public static final int NO_SQUAD = -1;

    /** 在服务端主线程定期构建的不可变玩家路由快照，供 SVC 音频线程无锁读取。 */
    public record PlayerRouteSnapshot(
            UUID playerId,
            String displayName,
            @Nullable TeamSide team,
            int squadId,
            boolean commandAuthorized,
            boolean inHub,
            boolean spectator
    ) { }

    private VoiceRoutingPolicy() { }

    /** 校验发送者是否有权使用指定语音频道。 */
    public static boolean canUseChannel(PlayerRouteSnapshot sender, VoiceChannel channel) {
        if (sender == null || channel == null || channel == VoiceChannel.PUBLIC) {
            return true;
        }
        return switch (channel) {
            case SQUAD -> sender.squadId() != NO_SQUAD;
            case COMMAND -> sender.commandAuthorized() && sender.team() != null;
            case PUBLIC -> true;
        };
    }

    /**
     * 判断听众是否可接收来自发送者的静态无线电语音（{@code SQUAD} / {@code COMMAND}）。
     */
    public static boolean canReceiveRadio(PlayerRouteSnapshot sender,
                                          PlayerRouteSnapshot listener,
                                          VoiceChannel channel) {
        if (sender == null || listener == null || sender.playerId().equals(listener.playerId())) {
            return false;
        }
        if (channel == VoiceChannel.SQUAD) {
            return sender.squadId() != NO_SQUAD
                    && sender.squadId() == listener.squadId()
                    && Objects.equals(sender.team(), listener.team());
        }
        if (channel == VoiceChannel.COMMAND) {
            return sender.team() != null
                    && sender.commandAuthorized()
                    && listener.commandAuthorized()
                    && Objects.equals(sender.team(), listener.team());
        }
        return false;
    }

    /**
     * 判断听众是否可听见发送者的近距离公共频道（{@code PUBLIC}）。
     *
     * <p>大厅模式下无阵营限制；实战中双方均有明确阵营且不同阵营时静音隔离。</p>
     */
    public static boolean canHearProximity(PlayerRouteSnapshot sender, PlayerRouteSnapshot listener) {
        if (sender == null || listener == null) {
            return true;
        }
        if (sender.inHub() || listener.inHub()) {
            return true;
        }
        return sender.team() == null || listener.team() == null || sender.team() == listener.team();
    }
}
