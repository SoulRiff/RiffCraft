package dev.riffcraft.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.riffcraft.RiffCraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * 一个小的 JSON 设置文件（{section: {key: value}}），不依赖任何加载器。
 * 第一次读写时才加载；{@link Value#set} 立即存盘；json 不存在而旧版 .toml 存在时，从 toml 迁移一次（toml 原样保留）。
 */
public final class RiffConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final String baseName;
    private final List<Value<?>> values = new ArrayList<>();
    private Supplier<Path> dir;
    private volatile boolean loaded;
    private volatile boolean fileExisted;                          // 加载时已有配置文件（json，或迁移自 toml）
    private volatile java.util.Set<String> fileKeys = java.util.Set.of();   // 加载时文件里已有的 "段.键"
    private volatile int epoch;   // 每次 reload 加 1：get() 据此发现自己读到的是 reload 中途的值

    /** baseName：不带扩展名的文件名（得到 baseName.json，迁移来源 baseName.toml）。 */
    public RiffConfig(String baseName, Supplier<Path> dir) {
        this.baseName = baseName;
        this.dir = dir;
    }

    public Value<String> string(String section, String key, String def, Predicate<String> valid) {
        return add(new Value<>(this, section, key, def,
                e -> e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null,
                v -> valid.test(v) ? v : null));
    }

    public Value<Boolean> bool(String section, String key, boolean def) {
        return add(new Value<>(this, section, key, def,
                e -> e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() ? e.getAsBoolean() : null,
                v -> v));
    }

    public Value<Integer> intRange(String section, String key, int def, int min, int max) {
        return add(new Value<>(this, section, key, def, e -> {
            Double d = number(e);
            return d == null || d != Math.rint(d) ? null : (Integer) (int) Math.max(min, Math.min(max, d));
        }, v -> Math.max(min, Math.min(max, v))));
    }

    public Value<Double> doubleRange(String section, String key, double def, double min, double max) {
        return add(new Value<>(this, section, key, def, e -> {
            Double d = number(e);
            return d == null ? null : Math.max(min, Math.min(max, d));
        }, v -> Double.isNaN(v) ? null : Math.max(min, Math.min(max, v))));
    }

    /** 字符串列表：非字符串/不合法的元素在读入时丢弃，重复项去重，顺序保留。 */
    public Value<List<String>> stringList(String section, String key, Predicate<String> itemValid) {
        return add(new Value<>(this, section, key, List.<String>of(), e -> {
            if (!e.isJsonArray()) return null;
            List<String> out = new ArrayList<>();
            for (JsonElement x : e.getAsJsonArray()) {
                if (x.isJsonPrimitive() && x.getAsJsonPrimitive().isString()) out.add(x.getAsString());
            }
            return out;
        }, v -> {
            List<String> out = new ArrayList<>();
            for (String x : v) if (x != null && itemValid.test(x) && !out.contains(x)) out.add(x);
            return List.copyOf(out);
        }));
    }

    private <T> Value<T> add(Value<T> v) {
        values.add(v);
        return v;
    }

    private static Double number(JsonElement e) {
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
        double d = e.getAsDouble();
        return Double.isFinite(d) ? d : null;
    }

    /** 立即写盘。 */
    public synchronized void save() {
        ensureLoaded();
        write();
    }

    /** 换个目录并重新读取（测试用；也可用于运行中切换配置目录）。 */
    public synchronized void reload(Supplier<Path> newDir) {
        dir = newDir;
        loaded = false;
        epoch++;   // 先撤下"已加载"标志，再重置：并发的 get() 要么等锁、要么看到旧值，不会看到被重置的默认值
        for (Value<?> v : values) v.reset();
        ensureLoaded();
    }

    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            try {
                load();
            } finally {
                loaded = true;   // 读完才对外可见；其他线程在锁上等到这里
            }
        }
    }

    private void load() {
        Path json = dir.get().resolve(baseName + ".json");
        Path toml = dir.get().resolve(baseName + ".toml");
        fileExisted = false;
        fileKeys = java.util.Set.of();
        try {
            if (Files.isRegularFile(json)) {
                JsonObject root = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
                recordKeys(root);
                apply(root);
            } else {
                if (Files.isRegularFile(toml)) {
                    JsonObject root = TomlLite.parse(Files.readString(toml));
                    recordKeys(root);
                    apply(root);
                    RiffCraft.LOG.info("Migrated {} to {}", toml.getFileName(), json.getFileName());
                }
                write();
            }
        } catch (IOException | RuntimeException e) {
            RiffCraft.LOG.warn("Could not read {}, using defaults: {}", json, e.toString());
        }
    }

    private void recordKeys(JsonObject root) {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Value<?> v : values) {
            JsonElement section = root.get(v.section);
            if (section != null && section.isJsonObject() && section.getAsJsonObject().has(v.key)) keys.add(v.section + "." + v.key);
        }
        fileKeys = keys;
        fileExisted = true;
    }

    /** 加载时配置文件（或待迁移的旧 toml）已存在、但里面没有这个键：说明这是升级前的老配置。 */
    public boolean loadedFromLegacyFile(String section, String key) {
        ensureLoaded();
        return fileExisted && !fileKeys.contains(section + "." + key);
    }

    private void apply(JsonObject root) {
        for (Value<?> v : values) {
            JsonElement section = root.get(v.section);
            if (section != null && section.isJsonObject() && section.getAsJsonObject().has(v.key)) {
                v.accept(section.getAsJsonObject().get(v.key));
            }
        }
    }

    private void write() {
        JsonObject root = new JsonObject();
        for (Value<?> v : values) {
            JsonObject section = root.has(v.section) ? root.getAsJsonObject(v.section) : new JsonObject();
            root.add(v.section, section);
            section.add(v.key, v.toJson());
        }
        try {
            Path file = dir.get().resolve(baseName + ".json");
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(root));
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            RiffCraft.LOG.warn("Could not save {}.json: {}", baseName, e.toString());
        }
    }

    /** 一个带默认值与校验（越界夹到范围内、非法值拒绝）的设置项。 */
    public static final class Value<T> {
        private final RiffConfig owner;
        private final String section;
        private final String key;
        private final T def;
        private final Function<JsonElement, T> reader;
        private final UnaryOperator<T> fix;
        private volatile T value;

        private Value(RiffConfig owner, String section, String key, T def, Function<JsonElement, T> reader, UnaryOperator<T> fix) {
            this.owner = owner;
            this.section = section;
            this.key = key;
            this.def = def;
            this.reader = reader;
            this.fix = fix;
            this.value = def;
        }

        public T get() {
            while (true) {
                int e = owner.epoch;
                owner.ensureLoaded();
                T v = value;
                if (owner.loaded && owner.epoch == e) return v;   // reload 恰好穿插进来就重读
            }
        }

        /** 非法值被忽略；合法值（越界的先夹住）有变化就存盘。 */
        public void set(T v) {
            T fixed = v == null ? null : fix.apply(v);
            if (fixed == null) return;
            synchronized (owner) {
                owner.ensureLoaded();
                if (fixed.equals(value)) return;
                value = fixed;
                owner.write();
            }
        }

        private void reset() { value = def; }

        private void accept(JsonElement e) {
            T read = reader.apply(e);
            T fixed = read == null ? null : fix.apply(read);
            if (fixed != null) value = fixed;
        }

        private JsonElement toJson() {
            T v = value;
            if (v instanceof Number n) return new JsonPrimitive(n);
            if (v instanceof Boolean b) return new JsonPrimitive(b);
            if (v instanceof List<?> l) {
                JsonArray a = new JsonArray();
                for (Object o : l) a.add(String.valueOf(o));
                return a;
            }
            return new JsonPrimitive(String.valueOf(v));
        }
    }
}
