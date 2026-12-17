package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.SongLimits;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 客户端：列出 {@code <游戏目录>/riffcraft/songs/} 里可以导入的 .riffsong（刻录机界面的文件列表）。
 * 文件来自社区，不可信：只列直接放在这个目录里、扩展名为 .riffsong 的普通文件（不进子目录、不跟符号链接）；
 * 超过 maxBytes 的只标 {@code tooLarge}，不读内容；{@link #inspect} 读文件时也按上限截断，不会把一个巨大的文件读进内存。
 */
public final class RiffSongLibrary {
    private RiffSongLibrary() {}

    /** 最多列这么多个（目录里塞几万个文件不该卡住界面）。 */
    public static final int MAX_ENTRIES = 500;

    public record Entry(Path file, String fileName, long size, boolean tooLarge) {}

    /** {@link #inspect} 的结果：song 解析失败（或没读到）时为 null，此时 problems 只有那一个原因。 */
    public record Inspection(RiffSong song, List<RiffSongFile.Problem> problems) {
        public Inspection {
            problems = List.copyOf(problems);
        }

        public boolean ok() { return song != null && problems.isEmpty(); }
    }

    /** 读不了文件时的问题键（语言键 riffcraft.riffsong.error.unreadable）。 */
    public static final String UNREADABLE = "unreadable";

    /** 列出 dir 里的 .riffsong，按文件名（不分大小写）排序。目录不存在或读不了就是空的。 */
    public static List<Entry> list(Path dir, long maxBytes) {
        List<Entry> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) return out;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (out.size() >= MAX_ENTRIES) break;
                Path name = p.getFileName();
                if (name == null || !name.toString().toLowerCase(Locale.ROOT).endsWith(".riffsong")) continue;
                try {
                    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;   // 目录、符号链接、设备文件都不要
                    long size = Files.size(p);
                    out.add(new Entry(p, name.toString(), size, size > maxBytes));
                } catch (IOException e) {
                    // 这一个读不了：跳过，其余照列
                }
            }
        } catch (IOException | RuntimeException e) {
            // 整个目录读不了：返回已经列出的
        }
        out.sort((a, b) -> a.fileName().compareToIgnoreCase(b.fileName()));
        return out;
    }

    /**
     * 读文件的全部字节，最多 maxBytes：不是普通文件（含符号链接）或读不了抛 {@code unreadable}，超过 maxBytes 抛 {@code file_too_large}。
     * 按 maxBytes + 1 截断读，文件在列出之后被换成巨大的也不会读进内存。
     */
    public static byte[] readBytes(Path file, long maxBytes) throws RiffSongException {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new RiffSongException(problem(UNREADABLE, ""));
            try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] b = in.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE - 8));
                if (b.length > maxBytes) throw new RiffSongException(problem("file_too_large", String.valueOf(maxBytes)));
                return b;
            }
        } catch (RiffSongException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new RiffSongException(problem(UNREADABLE, ""), e);
        }
    }

    /** 读文件、严格解析、再按服务器上限检查：问题列在界面上（解析失败时只有那一个）。上限用 {@link RiffSongFile#maxFileBytes}。 */
    public static Inspection inspect(Path file, SongLimits server) {
        byte[] bytes;
        try {
            bytes = readBytes(file, RiffSongFile.maxFileBytes(server));
        } catch (RiffSongException e) {
            return new Inspection(null, List.of(e.problem()));
        }
        return inspect(bytes, server);
    }

    /** 同上，字节已经读好（界面选中文件时读一次，上传用同一份字节）。 */
    public static Inspection inspect(byte[] bytes, SongLimits server) {
        RiffSong song;
        try {
            song = RiffSongFile.read(bytes);
        } catch (RiffSongException e) {
            return new Inspection(null, List.of(e.problem()));
        }
        return new Inspection(song, RiffSongFile.check(song, server));
    }

    private static RiffSongFile.Problem problem(String key, String arg) { return new RiffSongFile.Problem(key, arg); }
}
