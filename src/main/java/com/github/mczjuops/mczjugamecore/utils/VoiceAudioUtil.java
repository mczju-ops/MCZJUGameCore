package com.github.mczjuops.mczjugamecore.utils;

import org.bukkit.Bukkit;

import java.util.Objects;
import java.util.UUID;

/** 通过可选的 Simple Voice Chat 集成向指定玩家播放音频。 */
public final class VoiceAudioUtil {
    private VoiceAudioUtil() {
    }

    /**
     * 异步播放一段非定位音频，仅指定玩家可听见，包含在隔离语音组中的玩家。
     * 本方法必须在服务器主线程调用，播放开始后由语音服务处理。
     *
     * @param playerUuid 目标玩家的 UUID
     * @param pcm 48 kHz、16 位有符号、单声道 PCM 样本，播放使用独立副本
     * @return 已启动播放任务时为 true；音频为空、语音服务不可用或目标无法接收时为 false
     * @throws IllegalStateException 不在服务器主线程时
     * @throws NullPointerException 参数为 null 时
     */
    public static boolean playToPlayer(UUID playerUuid, short[] pcm) {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("语音播放必须在服务器主线程发起");
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(pcm, "pcm");
        return pcm.length > 0 && VoiceGroupUtil.playToPlayer(playerUuid, pcm);
    }
}
