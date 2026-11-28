package dev.riffcraft.net;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.platform.Network;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class PayloadRoundTripTest {
    private static <P> void roundTrip(StreamCodec<ByteBuf, P> codec, P msg) {
        ByteBuf buf = Unpooled.buffer();
        codec.encode(buf, msg);
        P back = codec.decode(buf);
        assertEquals(msg, back);
        assertEquals(0, buf.readableBytes(), "decoder must consume everything it was given");
    }

    @Test
    void everyPacketSurvivesEncodeDecode() {
        BlockPos pos = new BlockPos(-12, 70, 14);
        roundTrip(ModNetwork.PlayState.CODEC, new ModNetwork.PlayState(true, (byte) 11));
        roundTrip(ModNetwork.PlayStateUpdate.CODEC, new ModNetwork.PlayStateUpdate(40321, false, (byte) 3));
        roundTrip(ModNetwork.PedalBlockParam.CODEC, new ModNetwork.PedalBlockParam(pos, -1, 0.25f));
        roundTrip(ModNetwork.BoardPedalParam.CODEC, new ModNetwork.BoardPedalParam(pos, 4, 2, 0.75f));
        roundTrip(ModNetwork.Stomp.CODEC, new ModNetwork.Stomp(pos, 5));
        roundTrip(ModNetwork.AmpParam.CODEC, new ModNetwork.AmpParam(pos, 6, 1.0f));
        roundTrip(ModNetwork.PedalParam.CODEC, new ModNetwork.PedalParam(true, 1, 0.5f));
    }

    /** 记录登记了哪些包（id 和方向）的假 Network。 */
    private static final class RecordingNetwork implements Network {
        final List<String> toServer = new ArrayList<>();
        final List<String> toClient = new ArrayList<>();

        @Override public <P extends CustomPacketPayload> void toServer(CustomPacketPayload.Type<P> type,
                StreamCodec<? super RegistryFriendlyByteBuf, P> codec, BiConsumer<P, ServerPlayer> handler) {
            toServer.add(type.id().toString());
        }
        @Override public <P extends CustomPacketPayload> void toClient(CustomPacketPayload.Type<P> type,
                StreamCodec<? super RegistryFriendlyByteBuf, P> codec, Consumer<P> handler) {
            toClient.add(type.id().toString());
        }
        @Override public void sendToServer(CustomPacketPayload payload) {}
        @Override public void sendToTracking(Entity entity, CustomPacketPayload payload) {}
    }

    @Test
    void registersTheSameIdsAndDirectionsAsBefore() {
        RecordingNetwork n = new RecordingNetwork();
        ModNetwork.register(n);
        String m = RiffCraft.MODID + ":";
        assertEquals(Set.of(m + "amp_param", m + "pedal_param", m + "play_state", m + "stomp",
                m + "pedal_block_param", m + "board_pedal_param"), Set.copyOf(n.toServer));
        assertEquals(6, n.toServer.size());
        assertEquals(List.of(m + "play_state_update"), n.toClient);
    }
}
