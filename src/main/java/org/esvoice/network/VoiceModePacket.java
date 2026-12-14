package org.esvoice.network;

import net.minecraft.network.FriendlyByteBuf;
import org.esvoice.voice.VoiceChannel;

/**
 * 客户端请求切换无线电发射频道数据包（C2S）。
 */
public final class VoiceModePacket {
    private final VoiceChannel channel;

    public VoiceModePacket(VoiceChannel channel) {
        this.channel = channel == null ? VoiceChannel.PUBLIC : channel;
    }

    public VoiceChannel getChannel() {
        return channel;
    }

    public static void encode(VoiceModePacket packet, FriendlyByteBuf buffer) {
        buffer.writeByte(packet.channel.getId());
    }

    public static VoiceModePacket decode(FriendlyByteBuf buffer) {
        return new VoiceModePacket(VoiceChannel.fromId(buffer.readByte()));
    }
}
