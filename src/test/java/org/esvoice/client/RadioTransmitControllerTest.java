package org.esvoice.client;

import org.esvoice.voice.VoiceChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 无线电客户端发射状态机单元测试（验证防公麦泄漏、驳回重试与立即停止）。
 */
final class RadioTransmitControllerTest {

    @AfterEach
    void tearDown() {
        RadioTransmitController.resetForTest(null, null);
    }

    @Test
    void waitsForServerAckBeforeOpeningRadioMicAndRetriesAfterDenialCooldown() {
        AtomicLong clock = new AtomicLong(10_000L);
        List<VoiceChannel> sent = new ArrayList<>();
        RadioTransmitController.resetForTest(sent::add, clock::get);

        // 按下班组无线电键：应发送请求，但在服务端 ACK 之前不开启麦克风
        RadioTransmitController.update(VoiceChannel.SQUAD, false, true);
        assertEquals(List.of(VoiceChannel.SQUAD), sent);
        assertEquals(VoiceChannel.PUBLIC, RadioTransmitController.getActiveChannel());
        assertFalse(RadioTransmitController.shouldActivateMicrophone());

        // 服务端驳回（返回 PUBLIC）：1000ms 内按住不刷包
        RadioTransmitController.confirm(VoiceChannel.PUBLIC);
        clock.addAndGet(500L);
        RadioTransmitController.update(VoiceChannel.SQUAD, false, true);
        assertEquals(1, sent.size());

        // 满 1000ms 重试 1 次，服务端确认后开启无线电麦克风
        clock.addAndGet(500L);
        RadioTransmitController.update(VoiceChannel.SQUAD, false, true);
        assertEquals(2, sent.size());
        RadioTransmitController.confirm(VoiceChannel.SQUAD);
        assertEquals(VoiceChannel.SQUAD, RadioTransmitController.getActiveChannel());
        assertTrue(RadioTransmitController.shouldActivateMicrophone());

        // 松开按键应立刻回退 PUBLIC 并通知服务端
        RadioTransmitController.update(VoiceChannel.PUBLIC, false, true);
        assertEquals(VoiceChannel.PUBLIC, RadioTransmitController.getActiveChannel());
        assertFalse(RadioTransmitController.shouldActivateMicrophone());
        assertEquals(VoiceChannel.PUBLIC, sent.get(sent.size() - 1));
    }
}
