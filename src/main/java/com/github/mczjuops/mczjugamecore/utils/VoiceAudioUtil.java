package com.github.mczjuops.mczjugamecore.utils;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

/** 通过可选的 Simple Voice Chat 集成向指定玩家播放音频。 */
public final class VoiceAudioUtil {
    private static final int MAX_PENDING_LOADS = 4;
    private static final Set<CompletableFuture<Boolean>> pendingLoads = ConcurrentHashMap.newKeySet();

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
        requireMainThread();
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(pcm, "pcm");
        return pcm.length > 0 && VoiceGroupUtil.playToPlayer(playerUuid, pcm);
    }

    /**
     * 在后台从服务器磁盘加载 WAV 并向一名玩家播放，必须在服务器主线程调用。
     *
     * @param playerUuid 目标玩家的 UUID
     * @param path 可信普通文件的绝对路径或相对于服务器工作目录的路径
     * @return 播放已启动时为 true。语音不可用、目标无法接收、加载队列已满或核心停用时为 false。
     *         读取或格式错误会异常完成。文件须为 48 kHz、16 位有符号、单声道 PCM WAV，最长 60 秒。
     *         请异步处理结果，完成回调可能在后台线程运行。
     * @throws IllegalStateException 不在服务器主线程时
     * @throws NullPointerException 参数为 null 时
     */
    public static CompletionStage<Boolean> playFromFile(UUID playerUuid, Path path) {
        Objects.requireNonNull(path, "path");
        return loadAndPlay(playerUuid, () -> {
            if (!Files.isRegularFile(path)) throw new IOException("音频路径必须指向普通文件");
            return VoiceAudioSource.readWav(Files.newInputStream(path));
        }, null);
    }

    /**
     * 在后台加载子插件 JAR 内的 WAV 并向一名玩家播放，必须在服务器主线程调用。
     *
     * @param playerUuid 目标玩家的 UUID
     * @param owner 提供资源的子插件
     * @param resourcePath 相对于 JAR 根目录的路径，例如 {@code audio/start.wav}
     * @return 结果与 {@link #playFromFile(UUID, Path)} 一致。资源所属插件已停用时返回 false。
     * @throws IllegalStateException 不在服务器主线程时
     * @throws NullPointerException 参数为 null 时
     * @throws IllegalArgumentException 资源路径为空或以斜线开头时
     */
    public static CompletionStage<Boolean> playFromResource(UUID playerUuid, JavaPlugin owner, String resourcePath) {
        requireMainThread();
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(resourcePath, "resourcePath");
        if (resourcePath.isBlank() || resourcePath.startsWith("/")) {
            throw new IllegalArgumentException("音频资源路径必须相对于插件 JAR 根目录");
        }
        if (!owner.isEnabled()) return CompletableFuture.completedStage(false);
        return loadAndPlay(playerUuid, () -> {
            InputStream stream = owner.getResource(resourcePath);
            if (stream == null) throw new IOException("找不到插件音频资源：" + resourcePath);
            return VoiceAudioSource.readWav(stream);
        }, owner);
    }

    /**
     * <strong>高风险接口。</strong>服务器会主动访问外部地址。开发者必须在调用前确认域名、
     * 实际访问的地址和文件内容安全，仅使用自己控制或已经核实的音频直链。禁止传入玩家提供的链接。
     * 建议使用 HTTPS。接口仅接受 HTTP(S)，不跟随重定向，必须在服务器主线程调用。
     *
     * @param playerUuid 目标玩家的 UUID
     * @param uri 已核实的 HTTP(S) WAV 文件直链，不带用户凭据
     * @return 结果与 {@link #playFromFile(UUID, Path)} 一致。HTTP 请求失败会异常完成。
     * @throws IllegalStateException 不在服务器主线程时
     * @throws NullPointerException 参数为 null 时
     * @throws IllegalArgumentException URI 不是带主机名的 HTTP(S) 地址或包含用户凭据时
     */
    public static CompletionStage<Boolean> playFromTrustedUrl(UUID playerUuid, URI uri) {
        requireMainThread();
        Objects.requireNonNull(uri, "uri");
        String scheme = uri.getScheme();
        if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("必须使用无用户凭据的 HTTP(S) 音频直链");
        }
        return loadAndPlay(playerUuid, () -> VoiceAudioSource.readUrl(uri), null);
    }

    private static CompletionStage<Boolean> loadAndPlay(UUID playerUuid, AudioSource source,
                                                        @Nullable JavaPlugin owner) {
        requireMainThread();
        Objects.requireNonNull(playerUuid, "playerUuid");
        if (!VoiceGroupUtil.isAvailable() || pendingLoads.size() >= MAX_PENDING_LOADS) {
            return CompletableFuture.completedStage(false);
        }

        MCZJUGameCore core = MCZJUGameCore.getInstance();
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        pendingLoads.add(result);
        try {
            Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
                if (result.isDone()) return;
                try {
                    short[] samples = source.load();
                    if (result.isDone()) return;
                    Bukkit.getScheduler().runTask(core, () -> {
                        if (result.isDone()) return;
                        try {
                            result.complete((owner == null || owner.isEnabled()) && playToPlayer(playerUuid, samples));
                        } catch (RuntimeException | LinkageError e) {
                            result.completeExceptionally(e);
                        }
                    });
                } catch (IOException | RuntimeException e) {
                    result.completeExceptionally(e);
                }
            });
        } catch (RuntimeException e) {
            result.completeExceptionally(e);
        }
        return result.whenComplete((started, failure) -> pendingLoads.remove(result)).minimalCompletionStage();
    }

    static void cancelPendingLoads() {
        pendingLoads.forEach(result -> result.complete(false));
    }

    private static void requireMainThread() {
        if (!Bukkit.isPrimaryThread()) throw new IllegalStateException("语音播放必须在服务器主线程发起");
    }

    @FunctionalInterface
    private interface AudioSource {
        short[] load() throws IOException;
    }
}
