package org.esvoice.client;

import org.esvoice.network.EsvoiceNetwork;
import org.esvoice.network.VoiceModePacket;
import org.esvoice.voice.VoiceChannel;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 无线电发射状态机：开启无线电前必须等待服务端 ACK 防止公麦泄漏，停止发射立即生效。
 */
public final class RadioTransmitController {
    static final long DENIED_RETRY_MILLIS = 1_000L;

    private static volatile VoiceChannel activeChannel = VoiceChannel.PUBLIC;
    private static volatile boolean publicKeyDown;
    private static VoiceChannel requestedChannel = VoiceChannel.PUBLIC;
    private static long nextDeniedRetryMillis;
    private static Consumer<VoiceChannel> modeSender = ch -> EsvoiceNetwork.sendMode(new VoiceModePacket(ch));
    private static LongSupplier clockMillis = System::currentTimeMillis;

    private RadioTransmitController() { }

    public static VoiceChannel getActiveChannel() {
        return activeChannel;
    }

    public static boolean isRadioKeyDown() {
        return activeChannel.isRadio();
    }

    public static boolean shouldActivateMicrophone() {
        return publicKeyDown || isRadioKeyDown();
    }

    public static void update(VoiceChannel channel, boolean isPublicKeyDown, boolean connected) {
        publicKeyDown = connected && isPublicKeyDown;
        VoiceChannel next = channel == null ? VoiceChannel.PUBLIC : channel;
        long now = clockMillis.getAsLong();
        if (requestedChannel == next) {
            if (next.isRadio() && activeChannel == VoiceChannel.PUBLIC && now >= nextDeniedRetryMillis) {
                sendRequest(next, now);
            }
            return;
        }

        requestedChannel = next;
        if (!connected) {
            activeChannel = VoiceChannel.PUBLIC;
            nextDeniedRetryMillis = 0L;
            return;
        }

        if (next == VoiceChannel.PUBLIC) {
            activeChannel = VoiceChannel.PUBLIC;
        }
        sendRequest(next, now);
    }

    public static void confirm(VoiceChannel channel) {
        long now = clockMillis.getAsLong();
        if (channel == requestedChannel) {
            activeChannel = channel;
            nextDeniedRetryMillis = 0L;
        } else if (channel == VoiceChannel.PUBLIC) {
            activeChannel = VoiceChannel.PUBLIC;
            nextDeniedRetryMillis = now + DENIED_RETRY_MILLIS;
        }
    }

    /** 仅用于单元测试注入时钟与网络发送桩，并在结束后复位。 */
    static void resetForTest(Consumer<VoiceChannel> testSender, LongSupplier testClock) {
        activeChannel = VoiceChannel.PUBLIC;
        publicKeyDown = false;
        requestedChannel = VoiceChannel.PUBLIC;
        nextDeniedRetryMillis = 0L;
        modeSender = testSender != null ? testSender : ch -> EsvoiceNetwork.sendMode(new VoiceModePacket(ch));
        clockMillis = testClock != null ? testClock : System::currentTimeMillis;
    }

    private static void sendRequest(VoiceChannel channel, long now) {
        nextDeniedRetryMillis = channel.isRadio() ? now + DENIED_RETRY_MILLIS : 0L;
        modeSender.accept(channel);
    }
}
