package dev.riffcraft.jam.song;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * 唱片的制作信息（§19）：艺人 / 乐队名、制作人、备注。在录音台编辑，刻录时随歌复制进快照和唱片物品，导出时写进 .riffsong。
 * 构造只把 null 变成 ""；截断和过滤格式码用 {@link #sanitize()}（所有来自玩家或文件的值都要先过一遍）。
 */
public record Credits(String artist, String producer, String notes) {
    public static final int MAX_ARTIST = 32, MAX_PRODUCER = 32, MAX_NOTES = 64;
    public static final Credits EMPTY = new Credits("", "", "");

    public static final Codec<Credits> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("artist").forGetter(Credits::artist),
            Codec.STRING.fieldOf("producer").forGetter(Credits::producer),
            Codec.STRING.fieldOf("notes").forGetter(Credits::notes)
    ).apply(i, (a, p, n) -> new Credits(a, p, n).sanitize()));

    /** 网络：字符串定长，超长直接解码失败。 */
    public static final StreamCodec<ByteBuf, Credits> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.stringUtf8(MAX_ARTIST), Credits::artist,
            ByteBufCodecs.stringUtf8(MAX_PRODUCER), Credits::producer,
            ByteBufCodecs.stringUtf8(MAX_NOTES), Credits::notes,
            Credits::new);

    public Credits {
        artist = artist == null ? "" : artist;
        producer = producer == null ? "" : producer;
        notes = notes == null ? "" : notes;
    }

    /** 按长度截断（艺人 ≤ 32、制作人 ≤ 32、备注 ≤ 64）并去掉格式码和控制字符，沿用 {@link SongService#sanitize}。 */
    public Credits sanitize() {
        return new Credits(SongService.sanitize(artist, MAX_ARTIST), SongService.sanitize(producer, MAX_PRODUCER),
                SongService.sanitize(notes, MAX_NOTES));
    }

    public boolean isEmpty() { return artist.isEmpty() && producer.isEmpty() && notes.isEmpty(); }

    /** 歌命令 SET_CREDITS 的文字：三个字段用换行连起来（sanitize 会去掉控制字符，所以字段里不会有换行）。 */
    public String encode() {
        Credits c = sanitize();
        return c.artist + "\n" + c.producer + "\n" + c.notes;
    }

    public static String encode(Credits c) { return c.encode(); }

    /** {@link #encode} 的反过程；少了字段按空，多出来的换行并进备注后被 sanitize 去掉。结果已截断、过滤。 */
    public static Credits decode(String text) {
        if (text == null || text.isEmpty()) return EMPTY;
        String[] f = text.split("\n", 3);
        return new Credits(f[0], f.length > 1 ? f[1] : "", f.length > 2 ? f[2] : "").sanitize();
    }
}
