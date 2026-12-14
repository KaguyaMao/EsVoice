package org.esvoice.network;

import net.minecraft.network.FriendlyByteBuf;
import org.esradial.es.net.CodecBounds;
import org.esradial.es.network.EsBufCodec;
import org.esvoice.voice.VoiceChannel;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 服务端推送给听众的实时说话者 HUD 通知数据包（S2C）。
 */
public final class VoiceSpeakingPacket {
    private static final int HAS_NAME_FLAG = 0x80;

    private final UUID speakerId;
    @Nullable
    private final String speakerName;
    private final VoiceChannel channel;

    public VoiceSpeakingPacket(UUID speakerId, @Nullable String speakerName, VoiceChannel channel) {
        this.speakerId = speakerId;
        this.speakerName = speakerName;
        this.channel = channel == null ? VoiceChannel.PUBLIC : channel;
    }

    public UUID getSpeakerId() {
        return speakerId;
    }

    @Nullable
    public String getSpeakerName() {
        return speakerName;
    }

    public VoiceChannel getChannel() {
        return channel;
    }

    public static void encode(VoiceSpeakingPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.speakerId);
        boolean hasName = packet.speakerName != null && !packet.speakerName.isEmpty();
        buffer.writeByte(packet.channel.getId() | (hasName ? HAS_NAME_FLAG : 0));
        if (hasName) {
            EsBufCodec.writeBoundedUtf(buffer, packet.speakerName, CodecBounds.MAX_STRING_ID);
        }
    }

    public static VoiceSpeakingPacket decode(FriendlyByteBuf buffer) {
        UUID speakerId = buffer.readUUID();
        int header = buffer.readByte() & 0xFF;
        boolean hasName = (header & HAS_NAME_FLAG) != 0;
        VoiceChannel channel = VoiceChannel.fromId(header & ~HAS_NAME_FLAG);
        String name = hasName ? EsBufCodec.readBoundedUtf(buffer, CodecBounds.MAX_STRING_ID) : null;
        return new VoiceSpeakingPacket(speakerId, name, channel);
    }
}
