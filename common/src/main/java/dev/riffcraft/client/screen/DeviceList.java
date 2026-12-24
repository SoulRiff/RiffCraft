package dev.riffcraft.client.screen;

import dev.riffcraft.audio.io.DeviceNames;

import java.util.ArrayList;
import java.util.List;

/**
 * K 菜单和设置向导共用的设备列表（纯逻辑）：第一项永远是 ""（系统默认），后面是枚举到的设备。
 * 一个设备都没有时也至少有"系统默认"，点按钮不会出错。
 */
public final class DeviceList {
    private final List<String> options;
    private int index;

    private DeviceList(List<String> options, int index) {
        this.options = options;
        this.index = index;
    }

    /**
     * @param found   枚举到的设备
     * @param wanted  配置里存的名字
     * @param loosely true = 按 {@link DeviceNames#resolve} 宽松匹配（输入设备）；false = 只认完全一致（输出设备）
     */
    public static DeviceList of(List<String> found, String wanted, boolean loosely) {
        List<String> opts = new ArrayList<>();
        opts.add("");
        opts.addAll(found);
        String match = wanted;
        if (loosely) {
            String r = DeviceNames.resolve(wanted, found);
            if (r != null) match = r;
        }
        return new DeviceList(opts, Math.max(0, opts.indexOf(match)));
    }

    public String selected() { return options.get(index); }

    /** 换到下一个（循环），返回新选中的。 */
    public String advance() {
        index = (index + 1) % options.size();
        return selected();
    }

    public int size() { return options.size(); }
}
