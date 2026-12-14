package org.esvoice.client;

import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.voice.client.ClientManager;
import de.maxhenkel.voicechat.voice.client.GroupPlayerIconOrientation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.esradial.es.api.EsServices;
import org.esradial.es.api.VoiceSpeakerSink;
import org.esradial.es.client.EsClientSessionRegistry;
import org.esradial.es.client.state.ClientBattlefieldView;
import org.esvoice.voice.VoiceChannel;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 语音说话人 HUD 与宿主汇聚桥。
 *
 * <p>改进点：1) 同步推送至 EsRadial {@link VoiceSpeakerSink}（与 Espetro {@code TacticalHud} 打通），
 * 宿主接管时自动隐藏独立叠层；2) 独立绘制时真实读取高级页的 7 项位置/缩放/方向配置；3) 登出自动清空。</p>
 */
public final class VoiceSpeakerHud {
    private static final long DISPLAY_MILLIS = 1_300L;
    private static final int AVATAR_SIZE = 8;
    private static final int ROW_HEIGHT = 10;
    private static final int ROW_PAD_X = 3;
    private static final int NAME_GAP = 3;
    private static final float BASE_SPEAKER_SCALE = 0.48F;
    private static final int CHAT_BOTTOM_INSET = 40;
    private static final int GAP_ABOVE_CHAT = 3;
    private static final int PUBLIC_BLUE = 0xFF55AAFF;
    private static final int SQUAD_GREEN = 0xFF55FF55;
    private static final int COMMAND_PURPLE = 0xFFAA55FF;

    private static final Map<UUID, SpeakerEntry> ACTIVE_SPEAKERS = new LinkedHashMap<>();
    private static boolean cleanupRegistered;

    private VoiceSpeakerHud() { }

    public static synchronized void ensureCleanupRegistered() {
        if (!cleanupRegistered) {
            cleanupRegistered = true;
            EsClientSessionRegistry.registerCleanup(VoiceSpeakerHud::clear);
        }
    }

    public static synchronized void clear() {
        ACTIVE_SPEAKERS.clear();
        pushToHostSink(List.of());
    }

    public static synchronized void onSpeaking(UUID speakerId, String speakerName, VoiceChannel channel) {
        ensureCleanupRegistered();
        updateSpeaker(speakerId, speakerName, channel, false);
    }

    public static synchronized void onLocalTransmit(UUID speakerId, String speakerName, VoiceChannel channel) {
        ensureCleanupRegistered();
        updateSpeaker(speakerId, speakerName, channel, true);
    }

    private static void updateSpeaker(UUID speakerId, String speakerName, VoiceChannel channel, boolean forceVisible) {
        SpeakerEntry entry = ACTIVE_SPEAKERS.get(speakerId);
        if (entry == null) {
            String resolvedName = speakerName != null ? speakerName : resolveName(speakerId);
            entry = new SpeakerEntry(speakerId, resolvedName);
            ACTIVE_SPEAKERS.put(speakerId, entry);
        } else if (speakerName != null) {
            entry.name = speakerName;
        }
        entry.channel = channel;
        entry.forceVisible |= forceVisible;
        entry.expiresAt = System.currentTimeMillis() + DISPLAY_MILLIS;
        pushSnapshotToSink();
    }

    public static void render(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.options.hideGui || minecraft.player == null
                || VoicechatClient.CLIENT_CONFIG == null
                || VoicechatClient.CLIENT_CONFIG.hideIcons.get()) {
            return;
        }

        List<SpeakerEntry> visible;
        boolean hostTakesOver;
        synchronized (VoiceSpeakerHud.class) {
            if (removeExpired(System.currentTimeMillis())) {
                pushSnapshotToSink();
            }
            hostTakesOver = EsServices.find(VoiceSpeakerSink.class)
                    .map(VoiceSpeakerSink::isTakingOverSpeakerHud)
                    .orElse(false);

            boolean showSelf = VoicechatClient.CLIENT_CONFIG.showOwnGroupIcon.get();
            visible = new ArrayList<>();
            for (SpeakerEntry speaker : ACTIVE_SPEAKERS.values()) {
                if (isVisible(speaker, minecraft.player.getUUID(), showSelf)) {
                    visible.add(speaker.copy());
                }
            }
        }

        if (VoicechatClient.CLIENT_CONFIG.showHudIcons.get()) {
            renderVoiceStatus(graphics, minecraft);
        }
        if (hostTakesOver || !VoicechatClient.CLIENT_CONFIG.showGroupHud.get() || visible.isEmpty()) {
            return;
        }

        float scaleCfg = VoicechatClient.CLIENT_CONFIG.groupHudIconScale.get().floatValue();
        float scale = Math.max(0.25F, BASE_SPEAKER_SCALE * (scaleCfg <= 0 ? 1.0F : scaleCfg));
        int offsetX = VoicechatClient.CLIENT_CONFIG.groupPlayerIconPosX.get();
        int offsetY = VoicechatClient.CLIENT_CONFIG.groupPlayerIconPosY.get();
        boolean horizontal = VoicechatClient.CLIENT_CONFIG.groupPlayerIconOrientation.get()
                == GroupPlayerIconOrientation.HORIZONTAL;

        int chatHeight = Math.max(20, minecraft.gui.getChat().getHeight());
        int stackBottom = graphics.guiHeight() - CHAT_BOTTOM_INSET - chatHeight - GAP_ABOVE_CHAT;
        int stackHeight = Math.round((horizontal ? 1 : visible.size()) * ROW_HEIGHT * scale);

        int originX = offsetX >= 0 ? Math.max(2, offsetX) : Math.max(2, graphics.guiWidth() + offsetX - 80);
        int originY = offsetY > 0 ? Math.min(graphics.guiHeight() - 16, offsetY)
                : offsetY < 0 ? Math.max(2, graphics.guiHeight() + offsetY - stackHeight)
                : Math.max(2, stackBottom - stackHeight);

        graphics.pose().pushPose();
        graphics.pose().translate(originX, originY, 0F);
        graphics.pose().scale(scale, scale, 1F);

        int cursorX = 0;
        int cursorY = 0;
        for (SpeakerEntry speaker : visible) {
            int textWidth = minecraft.font.width(speaker.name);
            int rowWidth = ROW_PAD_X + AVATAR_SIZE + NAME_GAP + textWidth + 2;
            graphics.fill(cursorX, cursorY - 1, cursorX + rowWidth, cursorY + AVATAR_SIZE + 1, 0x99000000);
            drawHead(graphics, skinFor(minecraft, speaker.id), cursorX + ROW_PAD_X, cursorY);
            graphics.drawString(minecraft.font, speaker.name,
                    cursorX + ROW_PAD_X + AVATAR_SIZE + NAME_GAP,
                    cursorY + Math.max(0, (AVATAR_SIZE - minecraft.font.lineHeight) / 2),
                    nameColor(speaker), true);
            if (horizontal) {
                cursorX += rowWidth + 4;
            } else {
                cursorY += ROW_HEIGHT;
            }
        }
        graphics.pose().popPose();
    }

    private static void renderVoiceStatus(GuiGraphics graphics, Minecraft minecraft) {
        var state = ClientManager.getPlayerStateManager();
        Component status;
        int color;
        if (state.isDisconnected()) {
            status = Component.translatable("hud.esvoice.status.disconnected");
            color = 0xFFFF6666;
        } else if (state.isDisabled()) {
            status = Component.translatable("hud.esvoice.status.disabled");
            color = 0xFFFFB44C;
        } else if (state.isMuted()) {
            status = Component.translatable("hud.esvoice.status.muted");
            color = 0xFFFFB44C;
        } else {
            return;
        }

        float cfgScale = VoicechatClient.CLIENT_CONFIG.hudIconScale.get().floatValue();
        float scale = Math.max(0.4F, 0.7F * (cfgScale <= 0 ? 1.0F : cfgScale));
        int textWidth = minecraft.font.width(status);
        int cfgX = VoicechatClient.CLIENT_CONFIG.hudIconPosX.get();
        int cfgY = VoicechatClient.CLIENT_CONFIG.hudIconPosY.get();
        int x = cfgX >= 0 ? Math.max(2, cfgX) : Math.max(2, graphics.guiWidth() + cfgX - Math.round(textWidth * scale) - 6);
        int y = cfgY >= 0 ? Math.max(2, cfgY) : Math.max(2, graphics.guiHeight() + cfgY - 14);

        graphics.pose().pushPose();
        graphics.pose().scale(scale, scale, 1F);
        int sx = Math.round(x / scale);
        int sy = Math.round(y / scale);
        graphics.fill(sx - 3, sy - 2, sx + textWidth + 3, sy + minecraft.font.lineHeight + 2, 0x99000000);
        graphics.drawString(minecraft.font, status, sx, sy, color, true);
        graphics.pose().popPose();
    }

    private static void pushSnapshotToSink() {
        List<VoiceSpeakerSink.SpeakerEntry> list = new ArrayList<>(ACTIVE_SPEAKERS.size());
        for (SpeakerEntry e : ACTIVE_SPEAKERS.values()) {
            list.add(new VoiceSpeakerSink.SpeakerEntry(e.id, e.name, e.channel.getId(), e.expiresAt));
        }
        pushToHostSink(list);
    }

    private static void pushToHostSink(List<VoiceSpeakerSink.SpeakerEntry> entries) {
        ClientBattlefieldView.setActiveSpeakers(entries);
        EsServices.find(VoiceSpeakerSink.class).ifPresent(sink -> sink.updateSpeakers(entries));
    }

    private static boolean removeExpired(long now) {
        boolean removed = false;
        Iterator<SpeakerEntry> iterator = ACTIVE_SPEAKERS.values().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().expiresAt < now) {
                iterator.remove();
                removed = true;
            }
        }
        return removed;
    }

    private static boolean isVisible(SpeakerEntry speaker, UUID localPlayerId, boolean showSelf) {
        return showSelf || speaker.forceVisible || !speaker.id.equals(localPlayerId);
    }

    private static String resolveName(UUID speakerId) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getConnection() != null) {
            PlayerInfo info = minecraft.getConnection().getPlayerInfo(speakerId);
            if (info != null) {
                return info.getProfile().getName();
            }
        }
        return speakerId.toString();
    }

    private static int nameColor(SpeakerEntry speaker) {
        return switch (speaker.channel) {
            case SQUAD -> SQUAD_GREEN;
            case COMMAND -> COMMAND_PURPLE;
            case PUBLIC -> PUBLIC_BLUE;
        };
    }

    private static ResourceLocation skinFor(Minecraft minecraft, UUID playerId) {
        if (minecraft.getConnection() != null) {
            PlayerInfo info = minecraft.getConnection().getPlayerInfo(playerId);
            if (info != null) {
                return info.getSkinLocation();
            }
        }
        return DefaultPlayerSkin.getDefaultSkin(playerId);
    }

    private static void drawHead(GuiGraphics graphics, ResourceLocation skin, int x, int y) {
        graphics.blit(skin, x, y, AVATAR_SIZE, AVATAR_SIZE, 8F, 8F, 8, 8, 64, 64);
        graphics.blit(skin, x, y, AVATAR_SIZE, AVATAR_SIZE, 40F, 8F, 8, 8, 64, 64);
    }

    private static final class SpeakerEntry {
        private final UUID id;
        private String name;
        private VoiceChannel channel = VoiceChannel.PUBLIC;
        private boolean forceVisible;
        private long expiresAt;

        private SpeakerEntry(UUID id, String name) {
            this.id = id;
            this.name = name;
        }

        private SpeakerEntry copy() {
            SpeakerEntry c = new SpeakerEntry(id, name);
            c.channel = channel;
            c.forceVisible = forceVisible;
            c.expiresAt = expiresAt;
            return c;
        }
    }
}
