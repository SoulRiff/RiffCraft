package dev.riffcraft.entity;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.JackHost;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.signal.CableEnd;
import dev.riffcraft.signal.CableType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * 一根连接线。两端各是"方块位置 + 插口"或"玩家（副手吉他的输出）"。
 * 实体位置 = 两端中点下方（下垂点），碰撞箱很小，左键打它就掉落成线。
 * 服务端每 10 tick 检查一次：端点还在、距离没超过上限，否则掉落。
 */
public class CableEntity extends Entity {
    private static final EntityDataAccessor<CompoundTag> DATA = SynchedEntityData.defineId(CableEntity.class, EntityDataSerializers.COMPOUND_TAG);

    private CableEnd a, b;
    private CableType type = CableType.INSTRUMENT_3M;
    private CompoundTag parsedFrom;

    public CableEntity(EntityType<? extends CableEntity> t, Level level) {
        super(t, level);
        noPhysics = true;
    }

    public static CableEntity create(Level level, CableEnd a, CableEnd b, CableType type) {
        CableEntity e = new CableEntity(ModRegistry.CABLE.get(), level);
        e.set(a, b, type);
        return e;
    }

    private void set(CableEnd a, CableEnd b, CableType type) {
        CompoundTag t = new CompoundTag();
        t.put("a", CableCodecs.toTag(a));
        t.put("b", CableCodecs.toTag(b));
        t.putString("type", type.name());
        entityData.set(DATA, t);
        parse();
    }

    private void parse() {
        CompoundTag t = entityData.get(DATA);
        if (t == parsedFrom) return;
        parsedFrom = t;
        a = CableCodecs.fromTag(t.getCompound("a")).orElse(null);
        b = CableCodecs.fromTag(t.getCompound("b")).orElse(null);
        try { type = CableType.valueOf(t.getString("type")); } catch (IllegalArgumentException ignored) {}
    }

    public CableEnd endA() { parse(); return a; }
    public CableEnd endB() { parse(); return b; }
    public CableType cableType() { parse(); return type; }

    public boolean uses(CableEnd e) { return e.equals(endA()) || e.equals(endB()); }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA, new CompoundTag());
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(DATA, tag.getCompound("cable"));
        parse();
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.put("cable", entityData.get(DATA));
    }

    /** 端点在世界中的位置；端点失效时为空。 */
    public static Optional<Vec3> endPosition(Level level, CableEnd e) {
        return endPosition(level, e, 1f);
    }

    /** 渲染用：玩家一端按 partialTick 插值（位置和身体朝向），线头跟着人走不抖。 */
    public static Optional<Vec3> endPosition(Level level, CableEnd e, float partialTick) {
        if (e == null) return Optional.empty();
        if (e.isPlayer()) {
            Player p = level.getPlayerByUUID(e.player().get());
            // 线插在某一把吉他上：那把吉他不在副手了（换了别的吉他、收进背包、扔掉）就算拔掉
            if (p == null || !e.pluggedInto(GuitarItem.idOf(p.getOffhandItem()))) return Optional.empty();
            // 吉他输出插孔在演奏者右胯附近
            float body = net.minecraft.util.Mth.rotLerp(partialTick, p.yBodyRotO, p.yBodyRot);
            Vec3 right = Vec3.directionFromRotation(0, body + 90);
            return Optional.of(p.getPosition(partialTick).add(0, 0.85, 0).subtract(right.scale(0.25)));
        }
        BlockPos pos = BlockPos.of(e.pos());
        if (!level.isLoaded(pos)) return Optional.empty();
        BlockState s = level.getBlockState(pos);
        if (!(s.getBlock() instanceof JackHost host) || !host.hasJack(s, e.jack())) return Optional.empty();
        return Optional.of(host.jackPosition(s, pos, e.jack()));
    }

    @Override
    public void tick() {
        super.tick();
        parse();
        Optional<Vec3> pa = endPosition(level(), a), pb = endPosition(level(), b);
        if (pa.isPresent() && pb.isPresent()) {
            Vec3 mid = pa.get().add(pb.get()).scale(0.5);
            setPos(mid.x, mid.y - 0.3, mid.z);
        }
        if (!level().isClientSide && tickCount % 10 == 0) {
            boolean ok = pa.isPresent() && pb.isPresent() && pa.get().distanceTo(pb.get()) <= type.maxLength();
            if (!ok) dropAndRemove();
        }
    }

    private void dropAndRemove() {
        if (level() instanceof ServerLevel) spawnAtLocation(new ItemStack(ModRegistry.cableItem(type)));
        discard();
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (isInvulnerableTo(source)) return false;
        if (!level().isClientSide && !isRemoved()) {
            boolean creative = source.getEntity() instanceof Player p && p.getAbilities().instabuild;
            if (creative) discard(); else dropAndRemove();
        }
        return true;
    }

    @Override
    public boolean isPickable() { return true; }

    @Override
    public boolean isAttackable() { return true; }

    @Override
    public boolean shouldRenderAtSqrDistance(double d) { return d < 96 * 96; }

    @Override
    public AABB getBoundingBoxForCulling() {
        parse();
        Optional<Vec3> pa = endPosition(level(), a), pb = endPosition(level(), b);
        if (pa.isEmpty() || pb.isEmpty()) return super.getBoundingBoxForCulling();
        return new AABB(pa.get(), pb.get()).inflate(1.0);
    }
}
