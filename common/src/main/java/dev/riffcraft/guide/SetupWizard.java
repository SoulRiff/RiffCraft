package dev.riffcraft.guide;

/**
 * 首次设置向导的纯逻辑状态机（不碰 Minecraft 类，方便测试）。
 * 翻页不受任何条件限制；back() 保留之前的状态（信号、回声回答）。时间都由调用方传入（毫秒）。
 * 这里只记录"看到了什么、玩家答了什么"，不改任何设置；设置由界面上复用的 K 菜单控件去改。
 */
public final class SetupWizard {
    public enum Page { INPUT, SIGNAL, LISTEN, LATENCY, DONE }

    public enum Os { MAC, WINDOWS, OTHER }

    /** 峰值要连续高于门线这么久才算"检测到信号"。 */
    static final long SIGNAL_HOLD_MS = 500;
    /** 进入"弹几下"页这么久还没信号，就显示排查提示。 */
    static final long SILENT_HELP_MS = 10_000;

    /** 判定"有信号"的最低门线（dB）：噪声门默认 −62 dB，声卡底噪和交流哼声就可能越过，所以向导至少按 −40 dB 判。 */
    static final double SIGNAL_FLOOR_DB = -40;

    private Page page = Page.INPUT;
    private boolean finished;
    private long aboveSince = -1;
    private boolean signalSeen;
    /** 本次进入 SIGNAL 页后第一次带时间的调用时刻；离开这页就清掉。 */
    private long signalPageSince = -1;
    private boolean heardTwice;

    public Page page() { return page; }

    public boolean finished() { return finished; }

    /** 下一页；在最后一页再按就是完成。 */
    public void next() {
        if (page == Page.DONE) { finished = true; return; }
        go(Page.values()[page.ordinal() + 1]);
    }

    public void back() {
        if (page.ordinal() > 0) go(Page.values()[page.ordinal() - 1]);
    }

    /** 跳过向导（进入完整设置），同样算完成。 */
    public void skip() { finished = true; }

    private void go(Page p) {
        page = p;
        signalPageSince = -1;
    }

    /** 每 tick 喂一次输入峰值和噪声门线（同一单位）。高于门线并连续 SIGNAL_HOLD_MS 才算有信号；中途掉下去重新计时。 */
    public void onLevel(float peak, float gate, long nowMs) {
        stampSignalPage(nowMs);
        if (peak > gate) {
            if (aboveSince < 0) aboveSince = nowMs;
            if (nowMs - aboveSince >= SIGNAL_HOLD_MS) signalSeen = true;
        } else {
            aboveSince = -1;
        }
    }

    public boolean signalSeen() { return signalSeen; }

    /** 给 onLevel 用的线性门线：噪声门和 SIGNAL_FLOOR_DB 取高的那个。 */
    public static float signalGate(double gateDb) {
        return (float) Math.pow(10, Math.max(gateDb, SIGNAL_FLOOR_DB) / 20);
    }

    /** 在 SIGNAL 页待了 SILENT_HELP_MS 还没信号。进页时刻取这一页第一次带时间的调用。 */
    public boolean showSilentHelp(long nowMs) {
        stampSignalPage(nowMs);
        return page == Page.SIGNAL && !signalSeen && nowMs - signalPageSince >= SILENT_HELP_MS;
    }

    private void stampSignalPage(long nowMs) {
        if (page == Page.SIGNAL && signalPageSince < 0) signalPageSince = nowMs;
    }

    /** "弹的时候有没有听到两遍声音或回音？"的回答。只影响是否显示说明。 */
    public void answerEcho(boolean heardTwice) { this.heardTwice = heardTwice; }

    public boolean showEchoHelp() { return heardTwice; }

    /** 没有信号时按系统给的排查提示。 */
    public static String silentHelpKey(Os os) {
        return switch (os) {
            case MAC -> "gui.riffcraft.wizard.silent.mac";
            case WINDOWS -> "gui.riffcraft.wizard.silent.windows";
            case OTHER -> "gui.riffcraft.wizard.silent.other";
        };
    }

    public static String titleKey(Page p) { return "gui.riffcraft.wizard." + p.name().toLowerCase(java.util.Locale.ROOT) + ".title"; }

    public static String bodyKey(Page p) { return "gui.riffcraft.wizard." + p.name().toLowerCase(java.util.Locale.ROOT) + ".body"; }
}
