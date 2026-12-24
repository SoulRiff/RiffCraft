package dev.riffcraft.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.riffcraft.RiffCraft;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 方块实体渲染器用的部件位置：生成器写在 assets/&lt;ns&gt;/riffcraft_parts/&lt;方块&gt;.json（例如 tools/gen_desk.py 的
 * REEL_PIVOTS、METER_ORIGINS），Java 只读、不手抄数字，离线预览和游戏里摆在同一个地方。
 * 坐标是朝北、主格坐标系（1/16 格；主格 x 0…16，观众右手边那格 x −16…0）。
 */
public record PartLayout(List<Vec> reelPivots, List<Meter> meters, @Nullable Turntable turntable, @Nullable Lathe lathe) {
    public record Vec(double x, double y, double z) {}

    /**
     * 唱机（tools/gen_turntable.py）：唱盘中心、唱臂转轴（主格坐标，在上面一格），唱臂静止 / 放到唱片上的转角
     * （度，绕 +y 右手定则，0 = 朝前 −z）。
     */
    public record Turntable(Vec platterCenter, Vec armPivot, float armRestDeg, float armPlayDeg) {}

    /**
     * 刻录机（tools/gen_lathe.py）：唱盘中心，刻纹头（针尖）从 headFrom（最外圈）沿直线走到 headTo（标签边），
     * 位置 = progress / 4（主格坐标，在右上那格）。
     */
    public record Lathe(Vec platterCenter, Vec headFrom, Vec headTo) {}

    /** 一条电平表：第一颗灯（电平最低）的左上角、每颗的步长、灯数，从第几颗起变黄 / 变红。 */
    public record Meter(Vec origin, Vec step, int count, int yellowFrom, int redFrom) {}

    public static final PartLayout EMPTY = new PartLayout(List.of(), List.of(), null, null);

    private static final Map<ResourceLocation, PartLayout> CACHE = new ConcurrentHashMap<>();

    /**
     * 严格解析：缺字段、类型不对都抛 IOException。没写的列表当空；没有唱机部分（armPivot）时 turntable 为 null，
     * 没有刻录机部分（headFrom）时 lathe 为 null。
     */
    public static PartLayout parse(Reader in) throws IOException {
        try {
            JsonObject o = JsonParser.parseReader(in).getAsJsonObject();
            if (!o.has("reel_pivots") && !o.has("meters") && !o.has("platterCenter")) throw new IOException("no parts in layout");
            List<Vec> pivots = new ArrayList<>();
            if (o.has("reel_pivots")) for (JsonElement e : o.getAsJsonArray("reel_pivots")) pivots.add(vec(e));
            List<Meter> meters = new ArrayList<>();
            if (o.has("meters")) {
                for (JsonElement e : o.getAsJsonArray("meters")) {
                    JsonObject m = e.getAsJsonObject();
                    meters.add(new Meter(vec(m.get("origin")), vec(m.get("step")), m.get("count").getAsInt(),
                            m.get("yellow_from").getAsInt(), m.get("red_from").getAsInt()));
                }
            }
            Turntable turntable = null;
            Lathe lathe = null;
            if (o.has("headFrom")) {
                lathe = new Lathe(vec(o.get("platterCenter")), vec(o.get("headFrom")), vec(o.get("headTo")));
            } else if (o.has("platterCenter")) {
                turntable = new Turntable(vec(o.get("platterCenter")), vec(o.get("armPivot")),
                        o.get("armRestDeg").getAsFloat(), o.get("armPlayDeg").getAsFloat());
            }
            return new PartLayout(List.copyOf(pivots), List.copyOf(meters), turntable, lathe);
        } catch (JsonParseException | IllegalStateException | NullPointerException | UnsupportedOperationException e) {
            throw new IOException("bad part layout: " + e.getMessage(), e);
        }
    }

    private static Vec vec(JsonElement e) throws IOException {
        JsonArray a = e.getAsJsonArray();
        if (a.size() != 3) throw new IOException("expected [x, y, z], got " + a);
        return new Vec(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    /** 部件位置文件的 id：assets/riffcraft/riffcraft_parts/&lt;name&gt;.json。渲染器存成常量，每帧不再拼字符串。 */
    public static ResourceLocation file(String name) { return RiffCraft.id("riffcraft_parts/" + name + ".json"); }

    /** 客户端：读这个文件（缓存到下一次资源重载）；读不到给 {@link #EMPTY} 并记一次日志。 */
    public static PartLayout get(ResourceLocation file) {
        return CACHE.computeIfAbsent(file, PartLayout::load);
    }

    private static PartLayout load(ResourceLocation file) {
        try (Reader r = Minecraft.getInstance().getResourceManager().openAsReader(file)) {
            return parse(r);
        } catch (IOException | RuntimeException e) {
            RiffCraft.LOG.warn("Cannot read part layout {}: {}", file, e.toString());
            return EMPTY;
        }
    }

    /** 资源重载时清缓存（和部件模型一起重新读）。 */
    public static void invalidate() { CACHE.clear(); }
}
