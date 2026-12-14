package org.esvoice.voice;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.packets.MicrophonePacket;
import de.maxhenkel.voicechat.api.packets.StaticSoundPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.esradial.es.api.EsServices;
import org.esradial.es.api.MatchContextService;
import org.esradial.es.model.TeamSide;
import org.esvoice.network.EsvoiceNetwork;
import org.esvoice.network.VoiceModeAckPacket;
import org.esvoice.network.VoiceSpeakingPacket;
import org.esvoice.voice.VoiceRoutingPolicy.PlayerRouteSnapshot;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 线程安全的战术语音频道路由器。
 *
 * <p>核心并发设计：服务端主线程每 tick 通过 {@link #refreshSnapshots(MinecraftServer)}
 * 原子更新 {@link #ROUTE_SNAPSHOTS}；Simple Voice Chat UDP 音频线程仅读取不可变快照，
 * 绝不跨线程访问 Minecraft 实体/维度或直接发包，全部发包均切回主线程执行。</p>
 */
public final class VoiceChannelRouter {
    static final long HUD_REFRESH_MILLIS = 600L;
    static final long HUD_BURST_TIMEOUT_MILLIS = 1_300L;
    private static final int MAX_PENDING_FRAMES_PER_PLAYER = 10;

    private static final Component NOT_IN_SQUAD_MESSAGE = Component.literal("§c未加入小队");
    private static final Component COMMAND_DENIED_MESSAGE =
            Component.literal("§c只有小队队长和阵营指挥官可以使用指挥频道。");

    private static final Map<UUID, VoiceChannel> REQUESTED_CHANNELS = new ConcurrentHashMap<>();
    private static final Map<UUID, PendingRadioStream> PENDING_RADIO_STREAMS = new ConcurrentHashMap<>();
    private static final Map<UUID, SpeakerHudState> HUD_STATES = new ConcurrentHashMap<>();
    /** 不可变快照表：仅由主线程写、UDP 音频线程无锁读。 */
    private static final Map<UUID, PlayerRouteSnapshot> ROUTE_SNAPSHOTS = new ConcurrentHashMap<>();

    private VoiceChannelRouter() { }

    public static void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, VoiceChannelRouter::onServerStarted);
        registration.registerEvent(MicrophonePacketEvent.class, VoiceChannelRouter::onMicrophonePacket, 100);
        registration.registerEvent(EntitySoundPacketEvent.class, VoiceChannelRouter::onPublicSoundPacket, -100);
    }

    /**
     * 在服务端主线程每 tick 刷新在线玩家的不可变路由快照，同时清理离线残留条目。
     */
    public static void refreshSnapshots(MinecraftServer server) {
        var matchCtx = EsServices.find(MatchContextService.class).orElse(null);
        boolean globalLobby = matchCtx != null && matchCtx.currentPhase().isLobbyLike();

        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            TeamSide team = matchCtx != null ? matchCtx.playerTeam(id) : null;
            int squadId = matchCtx != null ? matchCtx.playerSquadId(id) : VoiceRoutingPolicy.NO_SQUAD;
            boolean cmdAuth = matchCtx != null && (matchCtx.isSquadLeader(id) || matchCtx.isCommander(id));
            boolean inHub = globalLobby || (matchCtx == null && Level.OVERWORLD.equals(player.level().dimension()))
                    || (matchCtx != null && matchCtx.activeBattlefieldDimension() != null
                    && !matchCtx.activeBattlefieldDimension().equals(player.level().dimension()));
            ROUTE_SNAPSHOTS.put(id, new PlayerRouteSnapshot(
                    id, player.getName().getString(), team, squadId, cmdAuth, inHub, player.isSpectator()));
        }
        ROUTE_SNAPSHOTS.keySet().retainAll(online);
    }

    public static VoiceChannel setRequestedChannel(ServerPlayer player, VoiceChannel channel) {
        VoiceChannel requestedChannel = channel == null ? VoiceChannel.PUBLIC : channel;
        if (requestedChannel == VoiceChannel.PUBLIC) {
            REQUESTED_CHANNELS.remove(player.getUUID());
            return VoiceChannel.PUBLIC;
        }
        PlayerRouteSnapshot snapshot = snapshotOrResolveOnMainThread(player);
        if (requestedChannel == VoiceChannel.SQUAD && !VoiceRoutingPolicy.canUseChannel(snapshot, VoiceChannel.SQUAD)) {
            denyRadio(player, NOT_IN_SQUAD_MESSAGE);
            return VoiceChannel.PUBLIC;
        }
        if (requestedChannel == VoiceChannel.COMMAND && !VoiceRoutingPolicy.canUseChannel(snapshot, VoiceChannel.COMMAND)) {
            denyRadio(player, COMMAND_DENIED_MESSAGE);
            return VoiceChannel.PUBLIC;
        }

        REQUESTED_CHANNELS.put(player.getUUID(), requestedChannel);
        return requestedChannel;
    }

    public static void clearPlayer(UUID playerId) {
        REQUESTED_CHANNELS.remove(playerId);
        PendingRadioStream stream = PENDING_RADIO_STREAMS.remove(playerId);
        if (stream != null) {
            stream.close();
        }
        HUD_STATES.remove(playerId);
        HUD_STATES.values().forEach(state -> state.removeListener(playerId));
        ROUTE_SNAPSHOTS.remove(playerId);
    }

    public static void clearAll() {
        REQUESTED_CHANNELS.clear();
        PENDING_RADIO_STREAMS.values().forEach(PendingRadioStream::close);
        PENDING_RADIO_STREAMS.clear();
        HUD_STATES.clear();
        ROUTE_SNAPSHOTS.clear();
    }

    private static void onServerStarted(VoicechatServerStartedEvent event) {
        clearAll();
        registerCategory(event.getVoicechat(), VoiceChannel.SQUAD, "班组小队频道", "同一班组小队的无线语音");
        registerCategory(event.getVoicechat(), VoiceChannel.COMMAND, "指挥频道", "本阵营指挥官和小队队长的无线语音");
    }

    private static void registerCategory(VoicechatServerApi api, VoiceChannel channel,
                                         String name, String description) {
        api.registerVolumeCategory(api.volumeCategoryBuilder()
                .setId(channel.getCategoryId())
                .setName(name)
                .setDescription(description)
                .build());
    }

    /** 运行在 SVC UDP 音频线程：仅读取不可变快照，切回服务端主线程转发。 */
    private static void onMicrophonePacket(MicrophonePacketEvent event) {
        VoicechatConnection senderConnection = event.getSenderConnection();
        if (senderConnection == null
                || !(senderConnection.getPlayer().getPlayer() instanceof ServerPlayer sender)) {
            return;
        }

        byte[] opusAudio = event.getPacket().getOpusEncodedData();
        if (opusAudio.length == 0) {
            return;
        }
        MinecraftServer server = sender.getServer();
        if (server == null) {
            return;
        }

        UUID senderId = sender.getUUID();
        VoiceChannel channel = REQUESTED_CHANNELS.getOrDefault(senderId, VoiceChannel.PUBLIC);
        PlayerRouteSnapshot snapshot = ROUTE_SNAPSHOTS.get(senderId);

        PendingRadioStream stream = PENDING_RADIO_STREAMS.computeIfAbsent(senderId,
                ignored -> new PendingRadioStream(server, event.getVoicechat(), senderId));

        if (channel.isRadio()) {
            event.cancel();
            stream.enqueue(event.getPacket(), channel, opusAudio);
            return;
        }

        if (snapshot != null && (snapshot.inHub() || snapshot.spectator())) {
            event.cancel();
            stream.enqueue(event.getPacket(), VoiceChannel.PUBLIC, opusAudio);
        }
    }

    /** 运行在 SVC UDP 音频线程：仅使用不可变快照判断阵营隔离，HUD 通知切回主线程发包。 */
    private static void onPublicSoundPacket(EntitySoundPacketEvent event) {
        if (event.isCancelled() || !SoundPacketEvent.SOURCE_PROXIMITY.equals(event.getSource())
                || event.getPacket().getOpusEncodedData().length == 0) {
            return;
        }
        VoicechatConnection senderConnection = event.getSenderConnection();
        VoicechatConnection receiverConnection = event.getReceiverConnection();
        if (senderConnection == null || receiverConnection == null
                || !(senderConnection.getPlayer().getPlayer() instanceof ServerPlayer sender)
                || !(receiverConnection.getPlayer().getPlayer() instanceof ServerPlayer listener)) {
            return;
        }

        UUID senderId = sender.getUUID();
        UUID listenerId = listener.getUUID();
        PlayerRouteSnapshot senderSnap = ROUTE_SNAPSHOTS.get(senderId);
        PlayerRouteSnapshot listenerSnap = ROUTE_SNAPSHOTS.get(listenerId);

        if (!VoiceRoutingPolicy.canHearProximity(senderSnap, listenerSnap)) {
            event.cancel();
            return;
        }

        MinecraftServer server = sender.getServer();
        if (server != null) {
            String speakerName = senderSnap != null ? senderSnap.displayName() : null;
            scheduleHudNotify(server, listenerId, senderId, speakerName, VoiceChannel.PUBLIC);
        }
    }

    private static void routeRadioPacketOnMainThread(MinecraftServer server, VoicechatServerApi api,
                                                     UUID senderId, VoiceChannel channel, StaticSoundPacket packet) {
        ServerPlayer sender = server.getPlayerList().getPlayer(senderId);
        if (sender == null) {
            return;
        }
        PlayerRouteSnapshot senderSnap = snapshotOrResolveOnMainThread(sender);
        if (channel == VoiceChannel.PUBLIC) {
            routePublicPacket(server, api, sender, senderSnap, packet);
            return;
        }
        if (!VoiceRoutingPolicy.canUseChannel(senderSnap, channel)) {
            stopDeniedRadio(sender, channel == VoiceChannel.SQUAD ? NOT_IN_SQUAD_MESSAGE : COMMAND_DENIED_MESSAGE);
            return;
        }

        for (ServerPlayer listener : server.getPlayerList().getPlayers()) {
            PlayerRouteSnapshot listenerSnap = snapshotOrResolveOnMainThread(listener);
            if (!VoiceRoutingPolicy.canReceiveRadio(senderSnap, listenerSnap, channel)) {
                continue;
            }
            VoicechatConnection connection = api.getConnectionOf(listener.getUUID());
            if (connection == null || !connection.isConnected() || connection.isDisabled()) {
                continue;
            }
            api.sendStaticSoundPacketTo(connection, packet);
            notifyHudOnMainThread(listener, senderId, senderSnap.displayName(), channel);
        }
    }

    private static void routePublicPacket(MinecraftServer server, VoicechatServerApi api, ServerPlayer sender,
                                          PlayerRouteSnapshot senderSnap, StaticSoundPacket packet) {
        double range = Math.max(1.0D, api.getBroadcastRange());
        double rangeSq = range * range;
        double sx = sender.getX();
        double sy = sender.getEyeY();
        double sz = sender.getZ();

        for (ServerPlayer listener : server.getPlayerList().getPlayers()) {
            if (listener == sender || listener.level() != sender.level()) {
                continue;
            }
            PlayerRouteSnapshot listenerSnap = snapshotOrResolveOnMainThread(listener);
            if (!senderSnap.inHub()) {
                if (listener.distanceToSqr(sx, sy, sz) > rangeSq) {
                    continue;
                }
                if (!VoiceRoutingPolicy.canHearProximity(senderSnap, listenerSnap)) {
                    continue;
                }
            }
            VoicechatConnection connection = api.getConnectionOf(listener.getUUID());
            if (connection == null || !connection.isConnected() || connection.isDisabled()) {
                continue;
            }
            api.sendStaticSoundPacketTo(connection, packet);
            notifyHudOnMainThread(listener, sender.getUUID(), senderSnap.displayName(), VoiceChannel.PUBLIC);
        }
    }

    private static PlayerRouteSnapshot snapshotOrResolveOnMainThread(ServerPlayer player) {
        PlayerRouteSnapshot existing = ROUTE_SNAPSHOTS.get(player.getUUID());
        if (existing != null) {
            return existing;
        }
        var matchCtx = EsServices.find(MatchContextService.class).orElse(null);
        UUID id = player.getUUID();
        TeamSide team = matchCtx != null ? matchCtx.playerTeam(id) : null;
        int squadId = matchCtx != null ? matchCtx.playerSquadId(id) : VoiceRoutingPolicy.NO_SQUAD;
        boolean cmdAuth = matchCtx != null && (matchCtx.isSquadLeader(id) || matchCtx.isCommander(id));
        boolean inHub = (matchCtx != null && matchCtx.currentPhase().isLobbyLike())
                || (matchCtx == null && Level.OVERWORLD.equals(player.level().dimension()));
        PlayerRouteSnapshot built = new PlayerRouteSnapshot(
                id, player.getName().getString(), team, squadId, cmdAuth, inHub, player.isSpectator());
        ROUTE_SNAPSHOTS.put(id, built);
        return built;
    }

    private static void denyRadio(ServerPlayer player, Component message) {
        REQUESTED_CHANNELS.remove(player.getUUID());
        player.displayClientMessage(message, true);
    }

    private static void stopDeniedRadio(ServerPlayer player, Component message) {
        denyRadio(player, message);
        EsvoiceNetwork.acknowledgeMode(player, new VoiceModeAckPacket(VoiceChannel.PUBLIC));
    }

    private static void scheduleHudNotify(MinecraftServer server, UUID listenerId, UUID speakerId,
                                          String speakerName, VoiceChannel channel) {
        long now = System.currentTimeMillis();
        SpeakerHudState speakerState = HUD_STATES.computeIfAbsent(speakerId, ignored -> new SpeakerHudState());
        HudNotification notification = speakerState.notificationFor(listenerId, channel, now);
        if (notification == HudNotification.NONE) {
            return;
        }
        String sentName = notification == HudNotification.NEW_BURST ? speakerName : null;
        server.execute(() -> {
            ServerPlayer listener = server.getPlayerList().getPlayer(listenerId);
            if (listener != null) {
                String finalName = sentName;
                if (notification == HudNotification.NEW_BURST && finalName == null) {
                    ServerPlayer sp = server.getPlayerList().getPlayer(speakerId);
                    finalName = sp != null ? sp.getName().getString() : null;
                }
                EsvoiceNetwork.sendSpeaking(listener, new VoiceSpeakingPacket(speakerId, finalName, channel));
            }
        });
    }

    private static void notifyHudOnMainThread(ServerPlayer listener, UUID speakerId,
                                              String speakerName, VoiceChannel channel) {
        long now = System.currentTimeMillis();
        SpeakerHudState speakerState = HUD_STATES.computeIfAbsent(speakerId, ignored -> new SpeakerHudState());
        HudNotification notification = speakerState.notificationFor(listener.getUUID(), channel, now);
        if (notification != HudNotification.NONE) {
            String sentName = notification == HudNotification.NEW_BURST ? speakerName : null;
            EsvoiceNetwork.sendSpeaking(listener, new VoiceSpeakingPacket(speakerId, sentName, channel));
        }
    }

    private static UUID channelId(UUID senderId, VoiceChannel channel) {
        return UUID.nameUUIDFromBytes(("esvoice:" + channel.name() + ":" + senderId)
                .getBytes(StandardCharsets.UTF_8));
    }

    enum HudNotification {
        NONE, REFRESH, NEW_BURST
    }

    private static final class SpeakerHudState {
        private final Map<UUID, ListenerHudState> listeners = new ConcurrentHashMap<>();

        private HudNotification notificationFor(UUID listenerId, VoiceChannel channel, long now) {
            return listeners.computeIfAbsent(listenerId, ignored -> new ListenerHudState())
                    .notificationFor(channel, now);
        }

        private void removeListener(UUID listenerId) {
            listeners.remove(listenerId);
        }
    }

    static final class ListenerHudState {
        private final long[] lastAudioMillis = new long[VoiceChannel.values().length];
        private final long[] lastNotificationMillis = new long[VoiceChannel.values().length];

        synchronized HudNotification notificationFor(VoiceChannel channel, long now) {
            int index = channel.ordinal();
            long previousAudio = lastAudioMillis[index];
            boolean newBurst = previousAudio == 0L || now - previousAudio >= HUD_BURST_TIMEOUT_MILLIS;
            lastAudioMillis[index] = now;

            if (!newBurst && now - lastNotificationMillis[index] < HUD_REFRESH_MILLIS) {
                return HudNotification.NONE;
            }
            lastNotificationMillis[index] = now;
            return newBurst ? HudNotification.NEW_BURST : HudNotification.REFRESH;
        }
    }

    private record RadioFrame(VoiceChannel channel, StaticSoundPacket packet) { }

    private static final class PendingRadioStream implements Runnable {
        private final MinecraftServer server;
        private final VoicechatServerApi api;
        private final UUID senderId;
        private final UUID publicChannelId;
        private final UUID squadChannelId;
        private final UUID commandChannelId;
        private final ArrayDeque<RadioFrame> frames = new ArrayDeque<>(MAX_PENDING_FRAMES_PER_PLAYER);
        private boolean scheduled;
        private boolean closed;

        private PendingRadioStream(MinecraftServer server, VoicechatServerApi api, UUID senderId) {
            this.server = server;
            this.api = api;
            this.senderId = senderId;
            this.publicChannelId = channelId(senderId, VoiceChannel.PUBLIC);
            this.squadChannelId = channelId(senderId, VoiceChannel.SQUAD);
            this.commandChannelId = channelId(senderId, VoiceChannel.COMMAND);
        }

        private void enqueue(MicrophonePacket microphonePacket, VoiceChannel channel, byte[] opusAudio) {
            UUID streamChannelId = switch (channel) {
                case SQUAD -> squadChannelId;
                case COMMAND -> commandChannelId;
                case PUBLIC -> publicChannelId;
            };
            var builder = microphonePacket.staticSoundPacketBuilder()
                    .channelId(streamChannelId)
                    .opusEncodedData(opusAudio.clone());
            String category = channel.getCategoryId();
            if (category != null && !category.isEmpty()) {
                builder.category(category);
            }
            StaticSoundPacket radioPacket = builder.build();

            synchronized (this) {
                if (closed) {
                    return;
                }
                if (frames.size() >= MAX_PENDING_FRAMES_PER_PLAYER) {
                    frames.removeFirst();
                }
                frames.addLast(new RadioFrame(channel, radioPacket));
                if (scheduled) {
                    return;
                }
                scheduled = true;
            }
            server.execute(this);
        }

        @Override
        public void run() {
            while (true) {
                RadioFrame frame;
                synchronized (this) {
                    frame = frames.pollFirst();
                    if (frame == null || closed) {
                        frames.clear();
                        scheduled = false;
                        return;
                    }
                }
                routeRadioPacketOnMainThread(server, api, senderId, frame.channel, frame.packet);
            }
        }

        private synchronized void close() {
            closed = true;
            frames.clear();
        }
    }
}
