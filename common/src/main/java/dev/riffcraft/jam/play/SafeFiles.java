package dev.riffcraft.jam.play;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 客户端把导出结果写进游戏目录（导出 WAV、.riffsong）：先写 {@code <最终名>.tmp}，再原子改名成最终文件名；
 * 同名已存在就加 -2、-3……不覆盖；中途失败删掉 tmp 再抛出，不留半个文件。
 * 文件名只能是一个名字（不能带目录分隔符、不能是 . / ..），调用方先用 {@link WavExport#sanitizeName} 清洗。
 */
public final class SafeFiles {
    private SafeFiles() {}

    /** 往输出流里写内容（可抛 IOException）。WAV 是流式写的，不在内存里攒一整个文件。 */
    @FunctionalInterface
    public interface IOConsumer<T> {
        void accept(T t) throws IOException;
    }

    /** 写进 dir（不存在就建），返回最终路径。body 抛出的异常（含 RuntimeException）原样抛出，tmp 已删。 */
    public static Path writeUnique(Path dir, String fileName, IOConsumer<OutputStream> body) throws IOException {
        checkName(fileName);
        Files.createDirectories(dir);
        Path target = unique(dir, fileName);
        Path tmp = dir.resolve(target.getFileName() + ".tmp");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16)) {
                body.accept(out);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        return target;
    }

    /** 同上，内容是一整块字节（.riffsong 本来就在内存里）。 */
    public static Path writeUnique(Path dir, String fileName, byte[] data) throws IOException {
        return writeUnique(dir, fileName, out -> out.write(data));
    }

    private static void checkName(String fileName) {
        if (fileName == null || fileName.isEmpty() || fileName.equals(".") || fileName.equals("..")
                || fileName.indexOf('/') >= 0 || fileName.indexOf('\\') >= 0 || fileName.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("not a plain file name: " + fileName);
        }
    }

    /** dir 里还没有的名字：原名，或 {@code 名字-2.扩展名}、{@code 名字-3.扩展名}……。 */
    static Path unique(Path dir, String fileName) {
        Path p = dir.resolve(fileName);
        if (!Files.exists(p)) return p;
        int dot = fileName.lastIndexOf('.');
        String stem = dot <= 0 ? fileName : fileName.substring(0, dot), ext = dot <= 0 ? "" : fileName.substring(dot);
        for (int i = 2; ; i++) {
            p = dir.resolve(stem + "-" + i + ext);
            if (!Files.exists(p)) return p;
        }
    }
}
