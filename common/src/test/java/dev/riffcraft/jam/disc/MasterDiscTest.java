package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.TrackMeta;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MasterDiscTest {
    private static TrackMeta track(String recorder) {
        return RiffSongFixtures.meta(recorder, 1920, 1f, Vec3.ZERO, 0f, "", 0, -1, false, new byte[0], false);
    }

    private static DiscSnapshot snapshot(String name, String... recorders) {
        UUID id = UUID.randomUUID();
        List<TrackMeta> tracks = new ArrayList<>();
        for (String r : recorders) tracks.add(track(r));
        Song s = new Song(id, name, 120, 4, true, UUID.randomUUID(), Set.of(), tracks, -1L);
        return new DiscSnapshot(id, s, Direction.NORTH);
    }

    @Test
    void codecRoundTrip() {
        MasterDisc d = new MasterDisc(UUID.randomUUID(), "Riff", 133, 8, 3, List.of("Kai", "Bob"), 2,
                new Credits("Art", "Pro", "Notes"), LabelColors.DYES.get(DyeColor.CYAN), BURNED, "Kai");
        Tag nbt = MasterDisc.CODEC.encodeStart(NbtOps.INSTANCE, d).getOrThrow();
        assertEquals(d, MasterDisc.CODEC.parse(NbtOps.INSTANCE, nbt).getOrThrow());

        ByteBuf buf = Unpooled.buffer();
        MasterDisc.STREAM_CODEC.encode(buf, d);
        assertEquals(d, MasterDisc.STREAM_CODEC.decode(buf));
        assertEquals(0, buf.readableBytes());
    }

    @Test
    void ofSnapshotDedupesRecordersInTrackOrder() {
        DiscSnapshot snap = snapshot("Song", "A", "B", "A", "C");
        MasterDisc d = MasterDisc.of(snap);
        assertEquals(List.of("A", "B", "C"), d.recorders());
        assertEquals(snap.discId(), d.discId());
        assertEquals("Song", d.name());
        assertEquals(120, d.bpm());
        assertEquals(4, d.bars());
        assertEquals(4, d.trackCount());
    }

    @Test
    void capsRecordersAt8() {
        List<String> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) ten.add("P" + i);
        MasterDisc d = new MasterDisc(UUID.randomUUID(), "x".repeat(60), 120, 4, 10, ten);
        assertEquals(8, d.recorders().size());
        assertEquals(ten.subList(0, 8), d.recorders());
        assertEquals(48, d.name().length());
        MasterDisc longName = new MasterDisc(UUID.randomUUID(), "", 120, 4, 1, List.of("n".repeat(20)));
        assertEquals(16, longName.recorders().get(0).length());
        assertEquals(8, MasterDisc.of(snapshot("S", ten.toArray(new String[0]))).recorders().size());
    }

    private static void assertKey(Component c, String key, Object... args) {
        TranslatableContents t = assertInstanceOf(TranslatableContents.class, c.getContents());
        assertEquals(key, t.getKey());
        assertArrayEquals(args, t.getArgs());
    }

    @Test
    void tooltipLines() {
        // 平时：歌名、"BPM · 小节 · 轨数"、灰色的 Shift 提示
        List<Component> lines = new MasterDisc(UUID.randomUUID(), "My Song", 120, 4, 3, List.of("A", "B", "C")).tooltip(false);
        assertEquals(3, lines.size());
        assertEquals("My Song", lines.get(0).getString());
        assertKey(lines.get(1), "tooltip.riffcraft.master_disc.summary", 120, 4, 3);
        assertKey(lines.get(2), "tooltip.riffcraft.master_disc.shift_hint");
        assertEquals(ChatFormatting.DARK_GRAY.getColor(), lines.get(2).getStyle().getColor().getValue());

        List<Component> untitled = new MasterDisc(UUID.randomUUID(), "", 120, 4, 3, List.of("A")).tooltip(false);
        assertKey(untitled.get(0), "tooltip.riffcraft.master_disc.untitled");
    }

    private static final ZoneId UTC = ZoneId.of("UTC");
    /** 2026-12-13 10:00 UTC。 */
    private static final long BURNED = 1797156000000L;

    @Test
    void shiftTooltipLines() {
        List<String> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) ten.add("P" + i);
        MasterDisc full = new MasterDisc(UUID.randomUUID(), "S", 90, 8, 10, ten, 10,
                new Credits("Kessoku Band", "Seika", "first take"), LabelColors.DEFAULT_RGB, BURNED, "Kai");
        List<Component> l = full.tooltip(true, UTC);
        assertEquals(8, l.size());
        assertEquals("S", l.get(0).getString());
        assertKey(l.get(1), "tooltip.riffcraft.master_disc.summary", 90, 8, 10);
        assertKey(l.get(2), "tooltip.riffcraft.master_disc.artist", "Kessoku Band");
        assertKey(l.get(3), "tooltip.riffcraft.master_disc.producer", "Seika");
        assertKey(l.get(4), "tooltip.riffcraft.master_disc.recorders_more", "P0, P1, P2, P3, P4, P5, P6, P7", 10, 2);
        assertKey(l.get(5), "tooltip.riffcraft.master_disc.notes", "first take");
        assertKey(l.get(6), "tooltip.riffcraft.master_disc.burned_at", "2026-12-13");
        assertKey(l.get(7), "tooltip.riffcraft.master_disc.burned_by", "Kai");

        // 空字段那一行不出；导入的唱片（burnedBy 为空）显示"导入"；没有刻录时间就不显示日期
        MasterDisc sparse = new MasterDisc(UUID.randomUUID(), "S", 90, 8, 1, List.of("A"), 1,
                new Credits("", "Seika", ""), LabelColors.DEFAULT_RGB, 0L, "");
        List<Component> m = sparse.tooltip(true, UTC);
        assertEquals(5, m.size());
        assertKey(m.get(2), "tooltip.riffcraft.master_disc.producer", "Seika");
        assertKey(m.get(3), "tooltip.riffcraft.master_disc.recorders", "A");
        assertKey(m.get(4), "tooltip.riffcraft.master_disc.burned_imported");
    }

    @Test
    void labelColorDefaultsAndValidates() {
        MasterDisc d = new MasterDisc(UUID.randomUUID(), "S", 120, 4, 1, List.of("A"));
        assertEquals(LabelColors.DEFAULT_RGB, d.labelColor());
        int blue = LabelColors.DYES.get(DyeColor.BLUE);
        MasterDisc b = d.withLabelColor(blue);
        assertEquals(blue, b.labelColor());
        assertEquals(d.discId(), b.discId());
        assertEquals(LabelColors.DEFAULT_RGB, d.withLabelColor(0x123456).labelColor());
    }

    @Test
    void ofSnapshotCarriesCreditsAndBurner() {
        UUID id = UUID.randomUUID();
        Song s = new Song(id, "N", 120, 4, true, UUID.randomUUID(), Set.of(), List.of(track("A")), -1L,
                new Credits("Art", "Pro", "Note"));
        MasterDisc d = MasterDisc.of(new DiscSnapshot(id, s, Direction.NORTH), BURNED, "Kai");
        assertEquals(new Credits("Art", "Pro", "Note"), d.credits());
        assertEquals(BURNED, d.burnedAtMs());
        assertEquals("Kai", d.burnedBy());
        assertEquals(1, d.recorderCount());
        assertEquals(LabelColors.DEFAULT_RGB, d.labelColor());
    }

    @Test
    void oldComponentWithoutNewFieldsStillLoads() {
        // Task 3 时的组件只有前 6 个字段；新字段读成默认值
        MasterDisc d = new MasterDisc(UUID.randomUUID(), "Riff", 133, 8, 2, List.of("Kai", "Bob"));
        CompoundTag nbt = (CompoundTag) MasterDisc.CODEC.encodeStart(NbtOps.INSTANCE, d).getOrThrow();
        for (String k : List.of("recorderCount", "credits", "labelColor", "burnedAt", "burnedBy")) nbt.remove(k);
        assertEquals(Set.of("disc", "name", "bpm", "bars", "tracks", "recorders"), nbt.getAllKeys());
        MasterDisc back = MasterDisc.CODEC.parse(NbtOps.INSTANCE, nbt).getOrThrow();
        assertEquals(d, back);
        assertEquals(2, back.recorderCount());
        assertEquals(Credits.EMPTY, back.credits());
    }

    @Test
    void streamCodecRejectsOversize() {
        // 歌名 49 个字符：超过定长 48，解码必须失败
        ByteBuf longName = Unpooled.buffer();
        UUIDUtil.STREAM_CODEC.encode(longName, UUID.randomUUID());
        ByteBufCodecs.STRING_UTF8.encode(longName, "x".repeat(49));
        ByteBufCodecs.VAR_INT.encode(longName, 120);
        ByteBufCodecs.VAR_INT.encode(longName, 4);
        ByteBufCodecs.VAR_INT.encode(longName, 1);
        ByteBufCodecs.VAR_INT.encode(longName, 0);
        assertThrows(RuntimeException.class, () -> MasterDisc.STREAM_CODEC.decode(longName));

        // 录音者 9 个：超过列表上限 8
        ByteBuf many = Unpooled.buffer();
        UUIDUtil.STREAM_CODEC.encode(many, UUID.randomUUID());
        ByteBufCodecs.STRING_UTF8.encode(many, "s");
        ByteBufCodecs.VAR_INT.encode(many, 120);
        ByteBufCodecs.VAR_INT.encode(many, 4);
        ByteBufCodecs.VAR_INT.encode(many, 9);
        ByteBufCodecs.VAR_INT.encode(many, 9);
        for (int i = 0; i < 9; i++) ByteBufCodecs.STRING_UTF8.encode(many, "p" + i);
        assertThrows(RuntimeException.class, () -> MasterDisc.STREAM_CODEC.decode(many));

        // 名字 17 个字符：超过定长 16
        ByteBuf longRecorder = Unpooled.buffer();
        UUIDUtil.STREAM_CODEC.encode(longRecorder, UUID.randomUUID());
        ByteBufCodecs.STRING_UTF8.encode(longRecorder, "s");
        ByteBufCodecs.VAR_INT.encode(longRecorder, 120);
        ByteBufCodecs.VAR_INT.encode(longRecorder, 4);
        ByteBufCodecs.VAR_INT.encode(longRecorder, 1);
        ByteBufCodecs.VAR_INT.encode(longRecorder, 1);
        ByteBufCodecs.STRING_UTF8.encode(longRecorder, "n".repeat(17));
        assertThrows(RuntimeException.class, () -> MasterDisc.STREAM_CODEC.decode(longRecorder));
    }
}
