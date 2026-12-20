package com.github.mczjuops.mczjugamecore.utils;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.player.PlayerExt;
import com.google.common.io.ByteStreams;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.logging.Level;

/** 通过已注册的 BungeeCord 通道向代理请求切换服务器。 */
public final class ServerTransfer {
    private ServerTransfer() {}

    /**
     * 在主线程按当前配置和队伍状态加入外部游戏。仅队长可带队，任一成员在游戏中时拒绝整队请求。
     * @param player 发起操作的玩家
     * @param gameId 外部游戏 ID，不能直接传入任意服务器名
     * @return 是否至少发出一次请求，代理端连接结果未知
     */
    public static boolean joinExternal(PlayerExt player, String gameId) {
        String server = MCZJUGameCore.getConfigManager().getExternalServer(gameId);
        if (server == null) {
            player.sender().warn("不存在该游戏");
            return false;
        }
        var party = player.getParty();
        if (party != null && !party.isLeader(player)) {
            player.sender().warn("只有队长可以带队进入外部游戏");
            return false;
        }
        var players = party == null ? List.of(player) : party.getAllPlayer();
        for (PlayerExt member : players) {
            if (member.isInGame()) {
                player.sender().warn("%s 仍在游戏中，请先退出游戏".formatted(member.getDisplayName()));
                return false;
            }
        }
        boolean sent = false;
        for (PlayerExt member : players) {
            if (!member.player().isOnline()) continue;
            try {
                connect(member.player(), server);
                sent = true;
            } catch (RuntimeException e) {
                MCZJUGameCore.getInstance().getLogger().log(Level.WARNING,
                        "无法为 %s 发送转服请求".formatted(member.player().getName()), e);
                player.sender().warn("无法为 %s 发送转服请求".formatted(member.getDisplayName()));
            }
        }
        return sent;
    }

    /**
     * 请求代理切换单个玩家的服务器，不处理队伍。
     * @param player 当前在线玩家
     * @param server 由服务端配置提供的代理服务器名
     */
    public static void connect(Player player, String server) {
        var out = ByteStreams.newDataOutput();
        out.writeUTF("Connect");
        out.writeUTF(server);
        player.sendPluginMessage(MCZJUGameCore.getInstance(), "BungeeCord", out.toByteArray());
    }
}
