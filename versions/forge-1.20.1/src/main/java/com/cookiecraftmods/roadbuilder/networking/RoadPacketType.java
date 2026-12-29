package com.cookiecraftmods.roadbuilder.networking;

import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.event.EventNetworkChannel;

import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

// one channel per wire ID. Replacement and offset intents share a Java class
public final class RoadPacketType<T extends RoadPacket> {
    private static final String VERSION = Integer.toString(PacketValidation.PROTOCOL_VERSION);
    private final ResourceLocation id;
    private final Function<FriendlyByteBuf, T> decoder;
    private EventNetworkChannel channel;
    private NetworkDirection direction;
    private BiConsumer<T, ServerPlayer> receiver;

    private RoadPacketType(ResourceLocation id, Function<FriendlyByteBuf, T> decoder) {
        this.id = id;
        this.decoder = decoder;
    }

    public static <T extends RoadPacket> RoadPacketType<T> create(
            ResourceLocation id, Function<FriendlyByteBuf, T> decoder
    ) {
        return new RoadPacketType<>(id, decoder);
    }

    public ResourceLocation id() {
        return id;
    }

    public T read(FriendlyByteBuf buffer) {
        return decoder.apply(buffer);
    }

    void registerC2S() {
        register(NetworkDirection.PLAY_TO_SERVER);
    }

    void registerS2C() {
        register(NetworkDirection.PLAY_TO_CLIENT);
    }

    private void register(NetworkDirection direction) {
        this.direction = direction;
        // As on Fabric, peers without the mod can join. Send only on advertised channels.
        var compatible = NetworkRegistry.acceptMissingOr(VERSION);
        channel = NetworkRegistry.newEventChannel(id, () -> VERSION, compatible, compatible);
        channel.addListener((NetworkEvent.ClientCustomPayloadEvent event) -> receive(event));
        channel.addListener((NetworkEvent.ServerCustomPayloadEvent event) -> receive(event));
    }

    private void receive(NetworkEvent event) {
        var context = event.getSource().get();
        NetworkHooks.validatePacketDirection(context.getDirection(), Optional.of(direction), context.getNetworkManager());
        T packet = read(event.getPayload());
        context.enqueueWork(() -> {
            if (!context.getNetworkManager().isConnected()) return;
            ServerPlayer sender = context.getSender();
            if (direction == NetworkDirection.PLAY_TO_CLIENT || sender != null) receiver.accept(packet, sender);
        });
        context.setPacketHandled(true);
    }

    boolean registerServerReceiver(BiConsumer<T, ServerPlayer> callback) {
        if (direction != NetworkDirection.PLAY_TO_SERVER || receiver != null) return false;
        receiver = callback;
        return true;
    }

    public boolean registerClientReceiver(Consumer<T> callback) {
        if (direction != NetworkDirection.PLAY_TO_CLIENT || receiver != null) return false;
        receiver = (packet, ignored) -> callback.accept(packet);
        return true;
    }

    public boolean canSend(Connection connection) {
        return connection.isConnected() && (connection.isMemoryConnection() || channel.isRemotePresent(connection));
    }

    public void send(Connection connection, RoadPacket packet) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        packet.write(buffer);
        connection.send(direction == NetworkDirection.PLAY_TO_SERVER
                ? new ServerboundCustomPayloadPacket(id, buffer)
                : new ClientboundCustomPayloadPacket(id, buffer));
    }
}
