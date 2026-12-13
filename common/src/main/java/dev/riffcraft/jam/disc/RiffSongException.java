package dev.riffcraft.jam.disc;

import java.io.IOException;

/** .riffsong 文件不合格：带一个可给玩家看的原因（语言键 + 参数）。{@link RiffSongFile#read} 只抛这一种异常。 */
public class RiffSongException extends IOException {
    private final RiffSongFile.Problem problem;

    public RiffSongException(RiffSongFile.Problem problem) {
        this(problem, null);
    }

    public RiffSongException(RiffSongFile.Problem problem, Throwable cause) {
        super(problem.key() + (problem.arg().isEmpty() ? "" : " (" + problem.arg() + ")"), cause);
        this.problem = problem;
    }

    public RiffSongFile.Problem problem() { return problem; }
}
