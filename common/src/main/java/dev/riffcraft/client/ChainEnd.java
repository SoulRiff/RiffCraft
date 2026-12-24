package dev.riffcraft.client;

import dev.riffcraft.signal.SignalGraph;
import java.util.Optional;
import net.minecraft.core.BlockPos;

/**
 * 信号链的终点：声音从哪出、要不要做箱体模拟（纯逻辑）。
 * 终点是录音台时声音从录音台出来；箱头接到录音台按一只箱体模拟；吉他直连录音台是干声。
 */
public record ChainEnd(Optional<BlockPos> amp, Optional<BlockPos> desk, BlockPos soundAt, boolean ampSim, int cabinets) {

    public static ChainEnd of(SignalGraph.Ok ok, int ampCabinets) {
        Optional<BlockPos> amp = ok.amp().map(n -> BlockPos.of(n.id()));
        Optional<BlockPos> desk = ok.desk().map(n -> BlockPos.of(n.id()));
        boolean sim = amp.isPresent();
        int cabs = !sim ? 0 : desk.isPresent() ? Math.max(1, ampCabinets) : ampCabinets;
        BlockPos at = desk.orElseGet(() -> amp.orElseThrow());
        return new ChainEnd(amp, desk, at, sim, cabs);
    }
}
