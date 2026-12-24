/**
 * RiffCraft 公开 API（版本见 {@link dev.riffcraft.api.RiffCraftApi#API_VERSION}）。
 * 附属模组只依赖这个包里的类型（以及 {@link dev.riffcraft.audio.dsp.Effect}）就能：
 * 加效果器（{@link dev.riffcraft.api.PedalDefinition} + {@code new PedalItem(def, props)}）、
 * 加音箱（{@link dev.riffcraft.api.AmpModel} + {@code new AmpHeadBlock(props, model)}）、
 * 在信号链里插入处理（{@link dev.riffcraft.api.ChainStage}）、拿到处理后的声音（{@link dev.riffcraft.api.AudioTap}）、
 * 让自己的方块串进信号链（{@link dev.riffcraft.api.PedalHost} + {@link dev.riffcraft.block.JackHost}）、
 * 监听琴弦磨损、演奏状态、录音台录音与播放（{@link dev.riffcraft.api.event}），读当前在放的歌（{@link dev.riffcraft.api.RiffCraftApi#currentSongs()}）。详见 docs/EXTENDING.md。
 */
package dev.riffcraft.api;
