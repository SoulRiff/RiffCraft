package dev.riffcraft.jam.disc;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.TrackMeta;
import io.netty.buffer.ByteBuf;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 母带唱片物品上的数据组件 {@code riffcraft:master_disc}：只存快照的 UUID 和悬停要显示的摘要，音频不进物品 NBT。
 * 构造时清洗：歌名 ≤ 48、每个录音者名字 ≤ 16（去格式码，沿用 {@link SongService#sanitize}），录音者最多 8 个。
 */
public record MasterDisc(UUID discId, String name, int bpm, int bars, int trackCount, List<String> recorders) {
    /** 悬停里最多列出的录音者数。 */
    public static final int MAX_RECORDERS = 8;

    public static final Codec<MasterDisc> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("disc").forGetter(MasterDisc::discId),
            Codec.STRING.fieldOf("name").forGetter(MasterDisc::name),
            Codec.intRange(SongLimits.MIN_BPM, SongLimits.MAX_BPM).fieldOf("bpm").forGetter(MasterDisc::bpm),
            Codec.intRange(SongLimits.MIN_BARS, SongLimits.MAX_BARS).fieldOf("bars").forGetter(MasterDisc::bars),
            Codec.intRange(0, SongPayloads.MAX_TRACKS).fieldOf("tracks").forGetter(MasterDisc::trackCount),
            Codec.STRING.sizeLimitedListOf(MAX_RECORDERS).fieldOf("recorders").forGetter(MasterDisc::recorders)
    ).apply(i, MasterDisc::new));

    /** 网络：字符串定长（超长直接解码失败），列表上限 8。 */
    public static final StreamCodec<ByteBuf, MasterDisc> STREAM_CODEC = StreamCodec.composite(
            UUIDUtil.STREAM_CODEC, MasterDisc::discId,
            ByteBufCodecs.stringUtf8(SongPayloads.MAX_NAME), MasterDisc::name,
            ByteBufCodecs.VAR_INT, MasterDisc::bpm,
            ByteBufCodecs.VAR_INT, MasterDisc::bars,
            ByteBufCodecs.VAR_INT, MasterDisc::trackCount,
            ByteBufCodecs.stringUtf8(SongPayloads.MAX_PLAYER_NAME).apply(ByteBufCodecs.list(MAX_RECORDERS)), MasterDisc::recorders,
            MasterDisc::new);

    public MasterDisc {
        Objects.requireNonNull(discId);
        name = SongService.sanitize(name, SongPayloads.MAX_NAME);
        List<String> r = new ArrayList<>();
        if (recorders != null) {
            for (String s : recorders) {
                if (r.size() == MAX_RECORDERS) break;
                r.add(SongService.sanitize(s, SongPayloads.MAX_PLAYER_NAME));
            }
        }
        recorders = List.copyOf(r);
    }

    /** 从快照得到组件：录音者按音轨顺序去重（空名字跳过）。 */
    public static MasterDisc of(DiscSnapshot snap) {
        Set<String> names = new LinkedHashSet<>();
        for (TrackMeta t : snap.song().tracks()) {
            String n = SongService.sanitize(t.recorderName(), SongPayloads.MAX_PLAYER_NAME);
            if (!n.isEmpty()) names.add(n);
        }
        var s = snap.song();
        return new MasterDisc(snap.discId(), s.name(), s.bpm(), s.bars(), s.tracks().size(), new ArrayList<>(names));
    }

    /** 悬停文字：歌名（空则"未命名"）、BPM、轨数、录音者（没有录音者时省略这一行）。 */
    public List<Component> tooltip() {
        List<Component> out = new ArrayList<>();
        out.add(name.isEmpty()
                ? Component.translatable("tooltip.riffcraft.master_disc.untitled").withStyle(ChatFormatting.GRAY)
                : Component.literal(name).withStyle(ChatFormatting.GRAY));
        out.add(Component.translatable("tooltip.riffcraft.master_disc.bpm", bpm).withStyle(ChatFormatting.DARK_GRAY));
        out.add(Component.translatable("tooltip.riffcraft.master_disc.tracks", trackCount).withStyle(ChatFormatting.DARK_GRAY));
        if (!recorders.isEmpty()) {
            out.add(Component.translatable("tooltip.riffcraft.master_disc.recorders", String.join(", ", recorders))
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
        return out;
    }
}
