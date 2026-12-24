package dev.riffcraft.jam.disc;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.TrackMeta;
import io.netty.buffer.ByteBuf;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.DyeColor;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 母带唱片物品上的数据组件 {@code riffcraft:master_disc}：只存快照的 UUID 和悬停要显示的摘要，音频不进物品 NBT。
 * <ul>
 * <li>构造时清洗：歌名 ≤ 48、每个录音者名字 ≤ 16（去格式码，沿用 {@link SongService#sanitize}），录音者最多存 8 个；</li>
 * <li>recorderCount：去重后的录音者总数（可能多于存下的 8 个，悬停里显示"另有 N 人"，N = 没列出的人数）；少于存下的个数或超过 32 时退回存下的个数；</li>
 * <li>credits：制作信息（§19）；labelColor：标签的染料，只属于这张物品、不改快照。存的是染料名，不认识的名字（或旧的 RGB 整数）读成默认红，
 * RGB 只在染色时按 {@link LabelColors#rgb} 查；</li>
 * <li>burnedAtMs：刻录时刻（Unix 毫秒，0 = 不显示日期）；burnedBy：刻录者名字，导入的唱片为 ""（悬停显示"导入"）。</li>
 * </ul>
 */
public record MasterDisc(UUID discId, String name, int bpm, int bars, int trackCount, List<String> recorders,
                         int recorderCount, Credits credits, DyeColor labelColor, long burnedAtMs, String burnedBy) {
    /** 悬停里最多列出的录音者数。 */
    public static final int MAX_RECORDERS = 8;

    /** 染料名：不认识的名字读成默认红（物品读不出来比颜色不对更糟）。 */
    private static final Codec<DyeColor> DYE_NAME = Codec.STRING.xmap(MasterDisc::dyeOrDefault, DyeColor::getSerializedName);

    /** 持久化：Task 3 之后加的字段都是可选的（缺了、类型不对都读成默认值），老物品照样能读。 */
    public static final Codec<MasterDisc> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("disc").forGetter(MasterDisc::discId),
            Codec.STRING.fieldOf("name").forGetter(MasterDisc::name),
            Codec.intRange(SongLimits.MIN_BPM, SongLimits.MAX_BPM).fieldOf("bpm").forGetter(MasterDisc::bpm),
            Codec.intRange(SongLimits.MIN_BARS, SongLimits.MAX_BARS).fieldOf("bars").forGetter(MasterDisc::bars),
            Codec.intRange(0, SongPayloads.MAX_TRACKS).fieldOf("tracks").forGetter(MasterDisc::trackCount),
            Codec.STRING.sizeLimitedListOf(MAX_RECORDERS).fieldOf("recorders").forGetter(MasterDisc::recorders),
            Codec.INT.lenientOptionalFieldOf("recorderCount", 0).forGetter(MasterDisc::recorderCount),
            Credits.CODEC.optionalFieldOf("credits", Credits.EMPTY).forGetter(MasterDisc::credits),
            DYE_NAME.lenientOptionalFieldOf("labelColor", LabelColors.DEFAULT).forGetter(MasterDisc::labelColor),
            Codec.LONG.optionalFieldOf("burnedAt", 0L).forGetter(MasterDisc::burnedAtMs),
            Codec.STRING.optionalFieldOf("burnedBy", "").forGetter(MasterDisc::burnedBy)
    ).apply(i, MasterDisc::new));

    private static final StreamCodec<ByteBuf, String> NAME = ByteBufCodecs.stringUtf8(SongPayloads.MAX_NAME);
    private static final StreamCodec<ByteBuf, String> PLAYER = ByteBufCodecs.stringUtf8(SongPayloads.MAX_PLAYER_NAME);
    private static final StreamCodec<ByteBuf, List<String>> RECORDERS = PLAYER.apply(ByteBufCodecs.list(MAX_RECORDERS));
    private static final StreamCodec<ByteBuf, DyeColor> DYE = ByteBufCodecs.stringUtf8(32)
            .map(MasterDisc::dyeOrDefault, DyeColor::getSerializedName);

    /** 网络：字符串定长（超长直接解码失败），列表上限 8。字段多于 composite 的 6 个，手写。 */
    public static final StreamCodec<ByteBuf, MasterDisc> STREAM_CODEC = StreamCodec.of((buf, d) -> {
        UUIDUtil.STREAM_CODEC.encode(buf, d.discId);
        NAME.encode(buf, d.name);
        ByteBufCodecs.VAR_INT.encode(buf, d.bpm);
        ByteBufCodecs.VAR_INT.encode(buf, d.bars);
        ByteBufCodecs.VAR_INT.encode(buf, d.trackCount);
        RECORDERS.encode(buf, d.recorders);
        ByteBufCodecs.VAR_INT.encode(buf, d.recorderCount);
        Credits.STREAM_CODEC.encode(buf, d.credits);
        DYE.encode(buf, d.labelColor);
        ByteBufCodecs.VAR_LONG.encode(buf, d.burnedAtMs);
        PLAYER.encode(buf, d.burnedBy);
    }, buf -> new MasterDisc(UUIDUtil.STREAM_CODEC.decode(buf), NAME.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
            ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf), RECORDERS.decode(buf),
            ByteBufCodecs.VAR_INT.decode(buf), Credits.STREAM_CODEC.decode(buf), DYE.decode(buf),
            ByteBufCodecs.VAR_LONG.decode(buf), PLAYER.decode(buf)));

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
        if (recorderCount < r.size() || recorderCount > SongPayloads.MAX_TRACKS) recorderCount = r.size();
        credits = credits == null ? Credits.EMPTY : credits.sanitize();
        labelColor = labelColor == null ? LabelColors.DEFAULT : labelColor;
        burnedAtMs = Math.max(0L, burnedAtMs);
        burnedBy = SongService.sanitize(burnedBy, SongPayloads.MAX_PLAYER_NAME);
    }

    /** 只有 Task 3 的六个字段：录音者总数 = 列出的个数，没有制作信息，默认红标签，没有刻录时间和刻录者。 */
    public MasterDisc(UUID discId, String name, int bpm, int bars, int trackCount, List<String> recorders) {
        this(discId, name, bpm, bars, trackCount, recorders, 0, Credits.EMPTY, LabelColors.DEFAULT, 0L, "");
    }

    /** 从快照得到组件：录音者按音轨顺序去重（空名字跳过），制作信息来自快照，标签默认红。导入时 burnedBy 传 ""。 */
    public static MasterDisc of(DiscSnapshot snap, long burnedAtMs, String burnedBy) {
        Set<String> names = new LinkedHashSet<>();
        for (TrackMeta t : snap.song().tracks()) {
            String n = SongService.sanitize(t.recorderName(), SongPayloads.MAX_PLAYER_NAME);
            if (!n.isEmpty()) names.add(n);
        }
        var s = snap.song();
        return new MasterDisc(snap.discId(), s.name(), s.bpm(), s.bars(), s.tracks().size(), new ArrayList<>(names),
                names.size(), s.credits(), LabelColors.DEFAULT, burnedAtMs, burnedBy);
    }

    /** 换标签颜色（刻录机里选）；null 用默认红。 */
    public MasterDisc withLabelColor(DyeColor dye) {
        return new MasterDisc(discId, name, bpm, bars, trackCount, recorders, recorderCount, credits, dye, burnedAtMs,
                burnedBy);
    }

    /** 染色用的 RGB：按当前调色板查。 */
    public int labelRgb() { return LabelColors.rgb(labelColor); }

    private static DyeColor dyeOrDefault(String name) {
        return DyeColor.byName(name, LabelColors.DEFAULT);
    }

    /** 悬停文字，日期按本机时区。 */
    public List<Component> tooltip(boolean shift) {
        return tooltip(shift, ZoneId.systemDefault());
    }

    /**
     * 平时：歌名（空则"未命名"）、"BPM · 小节 · 轨数"、灰色的 Shift 提示。
     * 按住 Shift：歌名、"BPM · 小节 · 轨数"，再依次是艺人、制作人、录音者（多于 8 人时显示"另有 N 人"）、备注、刻录日期、刻录者
     * （导入的唱片显示"导入"）；空字段那一行不出。
     */
    public List<Component> tooltip(boolean shift, ZoneId zone) {
        List<Component> out = new ArrayList<>();
        out.add(name.isEmpty()
                ? Component.translatable("tooltip.riffcraft.master_disc.untitled").withStyle(ChatFormatting.GRAY)
                : Component.literal(name).withStyle(ChatFormatting.GRAY));
        out.add(line("summary", bpm, bars, trackCount));
        if (!shift) {
            out.add(Component.translatable("tooltip.riffcraft.master_disc.shift_hint").withStyle(ChatFormatting.DARK_GRAY));
            return out;
        }
        if (!credits.artist().isEmpty()) out.add(line("artist", credits.artist()));
        if (!credits.producer().isEmpty()) out.add(line("producer", credits.producer()));
        if (!recorders.isEmpty()) {
            String names = String.join(", ", recorders);
            out.add(recorderCount > recorders.size()
                    ? line("recorders_more", names, recorderCount, recorderCount - recorders.size())
                    : line("recorders", names));
        }
        if (!credits.notes().isEmpty()) out.add(line("notes", credits.notes()));
        if (burnedAtMs > 0) out.add(line("burned_at", LocalDate.ofInstant(Instant.ofEpochMilli(burnedAtMs), zone).toString()));
        out.add(burnedBy.isEmpty() ? line("burned_imported") : line("burned_by", burnedBy));
        return out;
    }

    private static Component line(String key, Object... args) {
        return Component.translatable("tooltip.riffcraft.master_disc." + key, args).withStyle(ChatFormatting.DARK_GRAY);
    }
}
