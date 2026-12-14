package org.esvoice.network;

import net.minecraft.network.FriendlyByteBuf;
import org.esvoice.voice.VoiceChannel;

/**
 * 服务端确认或驳回频道切换数据包（S2C），已消除原无缓存反射调用。
 */
public final class VoiceModeAckPacket {
    private final VoiceChannel channel;

    public VoiceModeAckPacket(VoiceChannel channel) {
        this.channel = channel == null ? VoiceChannel.PUBLIC : channel;
    }

    public VoiceChannel getChannel() {
        return channel;
    }

    public static void encode(VoiceModeAckPacket packet, FriendlyByteBuf buffer) {
        buffer.writeByte(packet.channel.getId());
    }

    public static VoiceModeAckPacket decode(FriendlyByteBuf buffer) {
        return new VoiceModeAckPacket(VoiceChannel.fromId(buffer.readByte()));
    }
}
