package dev.riffcraft.client;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.JackHost;
import dev.riffcraft.block.WirelessReceiverBlock;
import dev.riffcraft.entity.CableEntity;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.signal.CableEnd;
import dev.riffcraft.signal.SignalGraph;
import dev.riffcraft.signal.SignalGraph.Edge;
import dev.riffcraft.signal.SignalGraph.Node;
import dev.riffcraft.signal.SignalGraph.NodeKind;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 客户端：把附近的连接线转成信号图，解析从本地玩家的吉他到箱头的路径。 */
public final class SignalScan {
    private SignalScan() {}

    public static final double SCAN_RADIUS = 48;

    public static SignalGraph.Result scan(Player player, ItemStack guitar) {
        Level level = player.level();
        Node me = new Node(NodeKind.GUITAR, player.getId());
        List<Edge> edges = new ArrayList<>();
        for (CableEntity c : level.getEntitiesOfClass(CableEntity.class, new AABB(player.blockPosition()).inflate(SCAN_RADIUS))) {
            if (c.cableType().speaker()) continue;   // 音箱线只在箱头和箱体之间，不参与乐器信号路径
            Node from = node(level, player, c.endA()), to = node(level, player, c.endB());
            if (from != null && to != null) edges.add(new Edge(from, to));
        }
        Optional<Node> receiver = Optional.empty();
        boolean inRange = false;
        BlockPos pair = guitar.get(ModRegistry.WIRELESS_PAIR.get());
        if (pair != null) {
            receiver = Optional.of(new Node(NodeKind.RECEIVER, pair.asLong()));
            inRange = level.isLoaded(pair) && level.getBlockState(pair).getBlock() instanceof WirelessReceiverBlock
                    && player.distanceToSqr(pair.getCenter()) <= WirelessReceiverBlock.RANGE * WirelessReceiverBlock.RANGE;
        }
        return SignalGraph.resolve(me, edges, receiver, inRange);
    }

    private static Node node(Level level, Player me, CableEnd e) {
        if (e == null) return null;
        if (e.isPlayer()) {
            boolean mine = e.player().get().equals(me.getUUID()) && e.pluggedInto(GuitarItem.idOf(me.getOffhandItem()));
            return mine ? new Node(NodeKind.GUITAR, me.getId()) : null;
        }
        BlockPos pos = BlockPos.of(e.pos());
        BlockState s = level.getBlockState(pos);
        return s.getBlock() instanceof JackHost host ? new Node(host.nodeKind(), e.pos()) : null;
    }

    /** 断线提示文字。 */
    public static Component describe(Level level, SignalGraph.Broken b) {
        Component name = switch (b.at().kind()) {
            case GUITAR -> Component.translatable("jack.riffcraft.guitar");
            // 接收器可能已被拆掉或所在区块没加载，直接用接收器的名字
            case RECEIVER -> ModRegistry.WIRELESS_RECEIVER.get().getName();
            default -> level.getBlockState(BlockPos.of(b.at().id())).getBlock().getName();
        };
        return Component.translatable("message.riffcraft.signal." + b.reason().name().toLowerCase(), name);
    }
}
