package dev.riffcraft.client.render;

import dev.riffcraft.jam.play.SongPlayback.ProjectionState;
import dev.riffcraft.jam.song.TrackMeta;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 投影的生命周期（只在渲染线程用；纯逻辑，投影本身和演奏状态表都在接口后面）：
 * <ul>
 * <li>每条有投影状态的音轨一个投影（按音轨 UUID）；外观（琴、皮肤、录音者）变了就释放旧的、新建一个；</li>
 * <li>每次 {@link #sync} 把姿势交给投影，并按投影自己的实体 id 登记演奏状态和电平（扫弦动画从那里读，和真人玩家同一条路径）；</li>
 * <li>音轨 / 回放没了、{@link #clear}（换世界、退出）时注销演奏状态、释放投影（连同它的皮肤贴图）。</li>
 * </ul>
 */
public final class ProjectionSet<H extends ProjectionSet.Handle> {
    /** 一个投影。 */
    public interface Handle {
        /** 登记演奏状态用的实体 id。 */
        int entityId();

        /** 跟到这一帧的姿势。 */
        void follow(ProjectionPose pose);

        /** 不再使用：释放贴图等资源。 */
        void release();
    }

    public interface Factory<H> {
        H create(TrackMeta meta);
    }

    /** 演奏状态表（真实实现：RemoteStates）。 */
    public interface PlayStates {
        void put(int entityId, boolean playing, int level);

        void remove(int entityId);
    }

    private record Entry<H>(TrackMeta meta, H handle) {}

    private final Factory<H> factory;
    private final PlayStates states;
    private final Map<UUID, Entry<H>> live = new HashMap<>();
    /** sync 里复用的集合（每帧都调，别每帧分配）。 */
    private final Set<UUID> seen = new HashSet<>();

    public ProjectionSet(Factory<H> factory, PlayStates states) {
        this.factory = factory;
        this.states = states;
    }

    /** 本帧所有投影状态（所有回放的并集）。 */
    public void sync(Collection<ProjectionState> all) {
        if (idle(all)) return;
        seen.clear();
        for (ProjectionState s : all) {
            UUID id = s.meta().id();
            if (!seen.add(id)) continue;
            Entry<H> e = live.get(id);
            if (e != null && !sameLook(e.meta(), s.meta())) {
                drop(e);
                e = null;
            } else if (e != null && e.meta() != s.meta()) {
                e = new Entry<>(s.meta(), e.handle());   // 只改了音量等：记下新对象，下一帧按引用比较就够了
                live.put(id, e);
            }
            if (e == null) {
                e = new Entry<>(s.meta(), factory.create(s.meta()));
                live.put(id, e);
            }
            ProjectionPose p = ProjectionPose.of(s);
            e.handle().follow(p);
            states.put(e.handle().entityId(), p.playing(), p.level());
        }
        Iterator<Map.Entry<UUID, Entry<H>>> it = live.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Entry<H>> e = it.next();
            if (!seen.contains(e.getKey())) {
                drop(e.getValue());
                it.remove();
            }
        }
    }

    /** 没有投影、这一帧也没有状态：什么都不用做（渲染据此直接返回）。 */
    public boolean idle(Collection<ProjectionState> all) { return live.isEmpty() && all.isEmpty(); }

    public void clear() {
        for (Entry<H> e : live.values()) drop(e);
        live.clear();
    }

    public int size() { return live.size(); }

    public void forEach(java.util.function.Consumer<H> c) {
        for (Entry<H> e : live.values()) c.accept(e.handle());
    }

    private void drop(Entry<H> e) {
        states.remove(e.handle().entityId());
        e.handle().release();
    }

    /** 投影的外观字段都一样（音量、静音、独奏、位置不算）。 */
    static boolean sameLook(TrackMeta a, TrackMeta b) {
        if (a == b) return true;   // 回放缓存了带皮肤的元数据，平常每帧是同一个对象，不必拷贝比较皮肤字节
        return a.recorder().equals(b.recorder()) && a.recorderName().equals(b.recorderName())
                && a.guitarId().equals(b.guitarId()) && a.color() == b.color() && a.strapColor() == b.strapColor()
                && a.strung() == b.strung() && a.slimArms() == b.slimArms()
                && Objects.equals(a.skinTextures(), b.skinTextures()) && Arrays.equals(a.skinPng(), b.skinPng());
    }
}
