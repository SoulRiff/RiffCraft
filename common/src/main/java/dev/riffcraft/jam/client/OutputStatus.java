package dev.riffcraft.jam.client;

/**
 * 远程音频输出的状态（纯逻辑，线程安全：整体替换不可变的 {@link Status}）。
 * OFF → opened → OK；失败 → RETRYING(原因)；设备被占用（多半是吉他独占着）、每秒再试 → WAITING(原因)；不可恢复 → GAVE_UP(原因)，之后 opened/failed 都不再改变它，
 * 直到 {@link #resetState()}（换设备）或 {@link #resetSession()}（新会话）。另带"每个会话只提示一次放弃"的判定。
 */
public final class OutputStatus {
    public enum State { OFF, OK, RETRYING, WAITING, GAVE_UP }

    public record Status(State state, String reason) {
        static final Status OFF = new Status(State.OFF, "");
    }

    /** K 菜单状态行用的翻译键：gui.riffcraft.others_output.{off,ok,retrying,waiting,gave_up}。 */
    public static String key(State s) { return "gui.riffcraft.others_output." + s.name().toLowerCase(java.util.Locale.ROOT); }

    private volatile Status status = Status.OFF;
    private volatile boolean noticeShown;

    public Status get() { return status; }

    public State state() { return status.state(); }

    public synchronized void opened() { if (status.state() != State.GAVE_UP) status = new Status(State.OK, ""); }

    public synchronized void failed(String reason) {
        if (status.state() != State.GAVE_UP) status = new Status(State.RETRYING, reason == null ? "" : reason);
    }

    /** 设备被占用，很快再试（不算失败、不退避）。 */
    public synchronized void waiting(String reason) {
        if (status.state() != State.GAVE_UP) status = new Status(State.WAITING, reason == null ? "" : reason);
    }

    public synchronized void gaveUp(String reason) { status = new Status(State.GAVE_UP, reason == null ? "" : reason); }

    /** 线程正常停下（登出）：放弃状态保留到 reset。 */
    public synchronized void stopped() { if (status.state() != State.GAVE_UP) status = Status.OFF; }

    /** 换了设备：清掉放弃状态（同一会话里不会再提示第二次）。 */
    public synchronized void resetState() { status = Status.OFF; }

    /** 新会话（登录）：清掉状态，也重新允许提示一次。 */
    public synchronized void resetSession() {
        status = Status.OFF;
        noticeShown = false;
    }

    /** 主线程每 tick 调：第一次看到 GAVE_UP 时返回 true（调用方提示玩家），本会话之后都返回 false。 */
    public synchronized boolean takeGiveUpNotice() {
        if (status.state() != State.GAVE_UP || noticeShown) return false;
        noticeShown = true;
        return true;
    }
}
