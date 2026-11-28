package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public class AmpHeadBlockEntity extends BlockEntity {
    /** 面板旋钮顺序（从左到右）：增益、低音、中音、高音、临场感、总音量。 */
    public static final String[] KNOBS = {"gain", "bass", "middle", "treble", "presence", "master"};
    public static final float[] DEFAULTS = {0.6f, 0.5f, 0.55f, 0.6f, 0.5f, 0.4f};

    private final float[] params = DEFAULTS.clone();

    public AmpHeadBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.AMP_HEAD_BE.get(), pos, state);
    }

    /** 音色类型由方块决定（旧存档的箱头没有这个字段，自然是 BRIT）。 */
    public dev.riffcraft.api.AmpModel model() {
        return getBlockState().getBlock() instanceof AmpHeadBlock b ? b.model() : dev.riffcraft.audio.dsp.AmpVoicing.BRIT;
    }

    public boolean isCombo() { return getBlockState().getBlock() instanceof AmpHeadBlock b && b.isCombo(); }

    /** 实际出声的箱体数：二合一自带喇叭，至少 1。 */
    public int effectiveCabinets() { return ComboRules.cabinetsFor(isCombo(), countCabinets()); }

    public float param(int i) { return params[i]; }
    public float[] params() { return params.clone(); }

    public void setParam(int i, float v) {
        if (i < 0 || i >= params.length) return;
        params[i] = dev.riffcraft.ui.KnobMath.sanitize(v);
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    /** 统计正下方同朝向叠放的箱体数量（0-2）。0 表示没组成完整音箱。 */
    public int countCabinets() {
        if (level == null) return 0;
        var facing = getBlockState().getValue(AmpHeadBlock.FACING);
        java.util.List<Long> stacked = new java.util.ArrayList<>(), cabled = new java.util.ArrayList<>();
        BlockPos p = worldPosition.below();
        while (stacked.size() < 2) {
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof CabinetBlock) || s.getValue(CabinetBlock.FACING) != facing) break;
            stacked.add(p.asLong());
            p = p.below();
        }
        // 另外：从本箱头"音箱输出"用音箱线接出去的箱体（与叠放的是同一台时只算一次）
        var out = dev.riffcraft.signal.CableEnd.block(worldPosition.asLong(), dev.riffcraft.signal.Jack.SPEAKER_OUT);
        for (var c : level.getEntitiesOfClass(dev.riffcraft.entity.CableEntity.class, new net.minecraft.world.phys.AABB(worldPosition).inflate(8))) {
            if (!out.equals(c.endA())) continue;
            var other = c.endB();
            if (other != null && !other.isPlayer() && level.getBlockState(BlockPos.of(other.pos())).getBlock() instanceof CabinetBlock) cabled.add(other.pos());
        }
        return CabinetCount.count(stacked, cabled, 2);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        for (int i = 0; i < KNOBS.length; i++) tag.putFloat(KNOBS[i], params[i]);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        for (int i = 0; i < KNOBS.length; i++) {
            if (tag.contains(KNOBS[i])) params[i] = dev.riffcraft.ui.KnobMath.sanitize(tag.getFloat(KNOBS[i]));
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
