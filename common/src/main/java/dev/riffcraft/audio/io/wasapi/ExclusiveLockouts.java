package dev.riffcraft.audio.io.wasapi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * "独占不稳定"锁定（{@link ExclusiveWatchdog} 触发后记下）：每设备、每侧一条，存在 {@link CrashSentinel} 锁文件旁边
 * （默认 config/{@value #FILE_NAME}），跨重启保留。被锁的那一侧在 {@link WasapiBackend} 的模式链里跳过独占
 * （原因 {@link WasapiBackend#UNSTABLE_REASON}）。玩家按 K 菜单"重试 WASAPI"（AudioEngine.retryWasapi）时 {@link #clear}，
 * 与解除崩溃保护是同一个按钮。
 *
 * <p>文件格式：每行 {@code capture<TAB>设备名} 或 {@code render<TAB>设备名}（设备名是 WASAPI 解析后的实际名字，
 * 与 K 菜单 / wasapiKey 里的名字同一来源）；{@code #} 开头是注释，认不出的行忽略。设备名里的换行 / 制表符按转义写，
 * 不会伪造出别的条目。
 *
 * <p>内存里有一份副本：只在构造时读文件，之后读都不碰磁盘（后端在音频线程打开设备时只拿快照）。
 * 写文件只在 lock / clear（引擎线程）：先写同目录的临时文件再原子改名（不支持原子改名时退回普通替换），崩在写一半不会留下截断的文件。
 * I/O 失败吞掉（内存里照样生效，只是不跨重启）。线程安全（synchronized）。
 *
 * <p>设备名为空 / null 的锁定（终审 M2）只在本次游戏的内存里生效、不存盘：读文件时空名字的行本来就被跳过，存进去只会让
 * 每次启动都重新触发、重新提示。
 */
public final class ExclusiveLockouts {
    public static final String FILE_NAME = "riffcraft-wasapi-exclusive.lockout";

    private final Path file;
    private final Set<String> keys = new LinkedHashSet<>();
    /** 设备名为空的锁定：只在本次游戏里（不存盘）。 */
    private final Set<String> sessionKeys = new LinkedHashSet<>();
    private int revision;

    /** @param file 存盘位置；null = 只在内存里（没有配置目录时） */
    public ExclusiveLockouts(Path file) {
        this.file = file;
        if (file == null) return;
        try {
            if (!Files.exists(file)) return;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                int tab = line.indexOf('\t');
                if (tab < 0) continue;
                String side = line.substring(0, tab), dev = unescape(line.substring(tab + 1));
                if (dev.isEmpty() || !(side.equals("capture") || side.equals("render"))) continue;
                keys.add(key(side.equals("capture"), dev));
            }
        } catch (IOException | RuntimeException ignored) {
            // 读不了：当作没有锁定（最坏是再试一次独占，看门狗会再锁）
        }
    }

    /** 一侧一个设备的键（{@link WasapiBackend#exclusiveLockouts} 用同样的键）。 */
    public static String key(boolean capture, String device) {
        return (capture ? "capture" : "render") + "\t" + (device == null ? "" : device);
    }

    public synchronized boolean isLocked(boolean capture, String device) {
        String k = key(capture, device);
        return keys.contains(k) || sessionKeys.contains(k);
    }

    /** 记下并存盘（设备名为空 / null：只记在本次游戏里，见类注释）；已经锁着返回 false。 */
    public synchronized boolean lock(boolean capture, String device) {
        if (device == null || device.isEmpty()) {
            if (!sessionKeys.add(key(capture, ""))) return false;
            revision++;
            return true;
        }
        if (!keys.add(key(capture, device))) return false;
        revision++;
        save();
        return true;
    }

    /** 只在本次游戏里锁定，不存盘；已经锁着返回 false。 */
    public synchronized boolean lockForSession(boolean capture, String device) {
        String k = key(capture, device);
        if (keys.contains(k) || !sessionKeys.add(k)) return false;
        revision++;
        return true;
    }

    /** 设备名能不能存盘（空 / null 只能本次游戏有效）。 */
    public static boolean persistable(String device) { return device != null && !device.isEmpty(); }

    /** 全部清掉并删除文件（"重试 WASAPI"）。 */
    public synchronized void clear() {
        if (!keys.isEmpty() || !sessionKeys.isEmpty()) revision++;
        keys.clear();
        sessionKeys.clear();
        if (file == null) return;
        try {
            Files.deleteIfExists(file);
        } catch (IOException | RuntimeException ignored) {
            // 删不掉：下次启动还会读到（玩家可以再按一次）
        }
    }

    public synchronized boolean isEmpty() { return keys.isEmpty() && sessionKeys.isEmpty(); }

    /** 快照（给后端打开时用；含只在本次游戏的）。 */
    public synchronized Set<String> keys() {
        Set<String> all = new LinkedHashSet<>(keys);
        all.addAll(sessionKeys);
        return Collections.unmodifiableSet(all);
    }

    /** 每次集合变化加一：引擎把它放进暂存流的键里，锁定 / 清除后不会恢复按旧模式开的流。 */
    public synchronized int revision() { return revision; }

    private void save() {
        if (file == null) return;
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            List<String> lines = new ArrayList<>();
            lines.add("# RiffCraft: devices whose WASAPI exclusive mode glitched; cleared by \"Retry WASAPI\" in the K menu");
            for (String k : keys) {
                int tab = k.indexOf('\t');
                lines.add(k.substring(0, tab) + "\t" + escape(k.substring(tab + 1)));
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException ignored) {
            // 只在内存里生效
            try { Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp")); } catch (IOException | RuntimeException ignored2) { }
        }
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static String unescape(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n == 't' ? '\t' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }
}
