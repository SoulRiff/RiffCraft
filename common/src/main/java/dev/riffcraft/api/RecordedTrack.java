package dev.riffcraft.api;

import java.util.UUID;

/**
 * 一条刚录好的音轨的公开信息（{@link dev.riffcraft.api.event.TrackRecordedEvent#getTrack()}，API v2，J2 新增）。
 * 音频数据和内部元数据不对外。
 *
 * @param id           音轨 UUID
 * @param recorder     录音者 UUID
 * @param recorderName 录音者当时的名字
 * @param samples      长度（48 kHz 采样数）
 */
public record RecordedTrack(UUID id, UUID recorder, String recorderName, int samples) {}
