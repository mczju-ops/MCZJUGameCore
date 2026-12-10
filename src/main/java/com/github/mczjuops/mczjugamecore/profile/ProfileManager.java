package com.github.mczjuops.mczjugamecore.profile;

import com.github.mczjuops.mczjugamecore.MCZJUGameCore;
import com.github.mczjuops.mczjugamecore.event.PlayerProfileLoadedEvent;
import com.github.mczjuops.mczjugamecore.item.LobbyMenuClock;
import com.github.mczjuops.mczjugamecore.item.MGCMaterial;
import com.github.mczjuops.mczjugamecore.utils.TextParser;
import com.github.mczjuops.mczjugamecore.utils.sender.impl.ConsoleSender;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class ProfileManager implements Listener {

    private final ConsoleSender logger = new ConsoleSender("MGC: %s".formatted(getClass().getSimpleName()));
    private final Map<UUID, ProfileData> playerProfileCache = new ConcurrentHashMap<>();
    private BukkitTask autoSaveTask;

    public void switchProfile(Player player, String targetProfileId) {

        ProfileData data = playerProfileCache.get(player.getUniqueId()); // 内存缓存
        UUID uuid = player.getUniqueId();
        String playerName = player.getName();

        // 主线程同步：捕获 + 应用
        String fromProfileId = data.currentProfileId();

        // 捕获当前状态并存入旧 profile
        PlayerSnapshot current = MCZJUGameCore.getProfileCapture().capture(player);
        data.putProfile(fromProfileId, current);

        // 取出目标 profile（null 表示首次进入，apply 会全清）
        PlayerSnapshot target = data.getProfile(targetProfileId);

        // 应用目标（含 closeInventory）
        MCZJUGameCore.getProfileCapture().apply(player, target);

        applyConfiguredProfileState(player, targetProfileId);

        // 更新当前 profile 记录
        data.setCurrentProfileId(targetProfileId);
        data.setPlayerName(playerName); // 同步最新名称

        // 异步落盘快照
        Map<String, PlayerSnapshot> profilesSnapshot = data.snapshotForSave();
        String currentId = data.currentProfileId();
        long ts = data.lastModified();

        if (!MCZJUGameCore.getInstance().isEnabled()) {
            try {
                MCZJUGameCore.getProfileStorageManager().save(
                        uuid, playerName,
                        currentId, profilesSnapshot, ts
                );
            } catch (IOException e) {
                logger.error("玩家 %s 的 profile 数据落盘失败：%s".formatted(playerName, e));
            }
        } else {
            Bukkit.getAsyncScheduler().runNow(MCZJUGameCore.getInstance(), _ -> {
                try {
                    MCZJUGameCore.getProfileStorageManager().save(
                            uuid, playerName,
                            currentId, profilesSnapshot, ts
                    );
                } catch (IOException e) {
                    logger.error("玩家 %s 的 profile 数据落盘失败：%s".formatted(playerName, e));
                }
            });
        }

        logger.info("将玩家 %s 的 profile 切换为 %s".formatted(playerName, currentId));
    }

    /**
     * 异步读取档案，在服务器线程恢复完成后触发 PlayerProfileLoadedEvent。
     * @param event 玩家登录事件；加载失败或玩家已离线时不触发档案加载完成事件
     */
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        MCZJUGameCore plugin = MCZJUGameCore.getInstance();

        Bukkit.getAsyncScheduler().runNow(plugin, _ -> {
            try {
                Optional<ProfileData> loaded = MCZJUGameCore.getProfileStorageManager().load(uuid);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        return;
                    }

                    // 存在该玩家的数据，设置 profile
                    if (loaded.isPresent()) {
                        ProfileData data = loaded.get();

                        playerProfileCache.put(uuid, data);
                        MCZJUGameCore.getProfileCapture().apply(
                                player,
                                data.getProfile(data.currentProfileId())
                        );
                        applyConfiguredProfileState(player, data.currentProfileId());
                        Bukkit.getPluginManager().callEvent(new PlayerProfileLoadedEvent(player));
                        return;
                    }

                    // 没有旧数据，可能是老玩家在首次安装插件后进入服务器，不要 apply 空的 profile，否则就清空原来的物品栏等数据了
                    ProfileData data = new ProfileData(
                            uuid,
                            player.getName(),
                            ProfileData.LOBBY_PROFILE_ID
                    );

                    // 把玩家当前物品栏捕获成初始 profile
                    PlayerSnapshot current =
                            MCZJUGameCore.getProfileCapture().capture(player);

                    data.putProfile(ProfileData.LOBBY_PROFILE_ID, current);
                    data.setCurrentProfileId(ProfileData.LOBBY_PROFILE_ID);
                    data.setPlayerName(player.getName());

                    playerProfileCache.put(uuid, data);
                    applyConfiguredProfileState(player, ProfileData.LOBBY_PROFILE_ID);

                    Map<String, PlayerSnapshot> profilesSnapshot = data.snapshotForSave();
                    String currentId = data.currentProfileId();
                    String nameForSave = data.playerName();
                    long ts = data.lastModified();

                    Bukkit.getAsyncScheduler().runNow(plugin, _ -> {
                        try {
                            MCZJUGameCore.getProfileStorageManager().save(
                                    uuid,
                                    nameForSave,
                                    currentId,
                                    profilesSnapshot,
                                    ts
                            );
                        } catch (IOException e) {
                            logger.error(
                                    "玩家 %s 的初始 profile 数据落盘失败：%s"
                                            .formatted(nameForSave, e)
                            );
                        }
                    });
                    Bukkit.getPluginManager().callEvent(new PlayerProfileLoadedEvent(player));
                });

            } catch (IOException e) {
                logger.error("玩家 %s 的 profile 加载失败：%s".formatted(player.getName(), e));
                Bukkit.getScheduler().runTask(plugin, () -> player.sendMessage(TextParser.parse("<red>加载物品栏失败，请询问管理员")));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        ProfileData data = playerProfileCache.remove(uuid);
        if (data == null) return;

        PlayerSnapshot last = MCZJUGameCore.getProfileCapture().capture(player);
        data.putProfile(data.currentProfileId(), last);
        data.setPlayerName(player.getName());

        // 快照（主线程）
        Map<String, PlayerSnapshot> profilesSnapshot = data.snapshotForSave();
        String currentId = data.currentProfileId();
        String playerName = data.playerName();
        long ts = data.lastModified();

        // 异步落盘 → 落盘完成后 evict 锁缓存
        Bukkit.getAsyncScheduler().runNow(MCZJUGameCore.getInstance(), _ -> {
            try {
                MCZJUGameCore.getProfileStorageManager().save(uuid, playerName, currentId, profilesSnapshot, ts);
            } catch (IOException e) {
                logger.error("玩家 %s 离线时 profile 数据落盘失败：%s".formatted(playerName, e));
            } finally {
                MCZJUGameCore.getProfileStorageManager().evict(uuid);
            }
        });
    }

    public void startAutoSave(long intervalTicks) {
        MCZJUGameCore plugin = MCZJUGameCore.getInstance();

        if (autoSaveTask != null) {
            autoSaveTask.cancel();
        }

        autoSaveTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::autoSaveOnlineProfiles,
                intervalTicks,
                intervalTicks
        );
    }

    private void autoSaveOnlineProfiles() {
        MCZJUGameCore plugin = MCZJUGameCore.getInstance();

        // 当前方法在主线程执行，可以安全 capture Player
        List<ProfileSaveJob> jobs = new ArrayList<>();

        for (Map.Entry<UUID, ProfileData> entry : playerProfileCache.entrySet()) {
            UUID uuid = entry.getKey();
            ProfileData data = entry.getValue();

            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                continue;
            }

            // 关键：把玩家当前状态捕获到当前 profile
            PlayerSnapshot current =
                    MCZJUGameCore.getProfileCapture().capture(player);

            data.putProfile(data.currentProfileId(), current);
            data.setPlayerName(player.getName());

            // 在主线程生成保存快照，异步线程只负责写文件
            jobs.add(new ProfileSaveJob(
                    uuid,
                    data.playerName(),
                    data.currentProfileId(),
                    data.snapshotForSave(),
                    data.lastModified()
            ));
        }

        if (jobs.isEmpty()) return;

        Bukkit.getAsyncScheduler().runNow(plugin, _ -> {
            for (ProfileSaveJob job : jobs) {
                try {
                    MCZJUGameCore.getProfileStorageManager().save(
                            job.uuid(),
                            job.playerName(),
                            job.currentProfileId(),
                            job.profilesSnapshot(),
                            job.lastModified()
                    );
                } catch (IOException e) {
                    logger.error("玩家 %s 的 profile 自动保存失败：%s".formatted(job.playerName(), e));
                }
            }
        });
    }

    public void stopAutoSave() {
        if (autoSaveTask != null) {
            autoSaveTask.cancel();
            autoSaveTask = null;
        }
    }

    /**
     * 在档案应用后设置大厅状态，并按配置整理随身物品和菜单钟。
     * @param player 玩家
     * @param profileId profile id
     */
    private void applyConfiguredProfileState(Player player, String profileId) {
        var config = MCZJUGameCore.getConfigManager();
        boolean lobbyProfile = ProfileData.LOBBY_PROFILE_ID.equals(profileId);
        boolean resetInventory = lobbyProfile && config.isLobbyInventoryResetEnabled();
        var registeredItem = MCZJUGameCore.getItemManager().get(MGCMaterial.LOBBY_MENU_CLOCK.toString());
        LobbyMenuClock lobbyMenuClock = registeredItem instanceof LobbyMenuClock clock ? clock : null;

        if (lobbyProfile) {
            player.clearActivePotionEffects();
            player.setGlowing(false);
            player.setInvulnerable(false);
            var maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) {
                // 小游戏可能通过基础值、属性修饰器或血量缩放改变显示上限，全部恢复为原版状态。
                for (var modifier : Set.copyOf(maxHealth.getModifiers())) {
                    maxHealth.removeModifier(modifier);
                }
                maxHealth.setBaseValue(20.0D);
            }
            var knockbackResistance = player.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (knockbackResistance != null) {
                for (var modifier : Set.copyOf(knockbackResistance.getModifiers())) {
                    knockbackResistance.removeModifier(modifier);
                }
                knockbackResistance.setBaseValue(knockbackResistance.getDefaultValue());
            }
            player.setHealthScaled(false);
            player.setHealth(20.0D);
            player.setAbsorptionAmount(0.0D);
            player.setFoodLevel(20);
            player.setSaturation(20.0F);
            player.setExhaustion(0.0F);
            player.setFireTicks(0);
            player.setFreezeTicks(0);
            player.setFallDistance(0.0F);
            player.setRemainingAir(player.getMaximumAir());

            player.sendPlayerListFooter(TextParser.parse(
                    "\n<#DEB12D><b>欢迎来到</b>MCZJU<b>小游戏世界</b>\n<yellow>通过小游戏菜单或大厅NPC加入游戏！"
            ));
        }

        if (resetInventory) {
            player.getInventory().clear();
        }

        if (lobbyMenuClock != null) {
            if (lobbyProfile && (resetInventory || config.isLobbyProfileFeaturesEnabled())) {
                lobbyMenuClock.ensureInFixedSlot(player);
            } else {
                lobbyMenuClock.ensureInFixedSlotIfPresent(player);
            }
        }

        if (!config.isLobbyProfileFeaturesEnabled()) {
            return;
        }

        if (!lobbyProfile) {
            player.removePotionEffect(PotionEffectType.SATURATION);
            return;
        }

        player.setGameMode(GameMode.ADVENTURE);
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SATURATION,
                PotionEffect.INFINITE_DURATION,
                0,
                true,
                false,
                false
        ));
    }

    // onDisable() 调用
    public void shutdown() {

        stopAutoSave();

        for (Map.Entry<UUID, ProfileData> entry : playerProfileCache.entrySet()) {
            UUID uuid = entry.getKey();
            Player p = Bukkit.getPlayer(uuid);
            ProfileData data = entry.getValue();

            if (p != null) {
                PlayerSnapshot last = MCZJUGameCore.getProfileCapture().capture(p);
                data.putProfile(data.currentProfileId(), last);
            }

            try {
                // 关服时同步写
                MCZJUGameCore.getProfileStorageManager().save(uuid, data.playerName(), data.currentProfileId(),
                        data.snapshotForSave(), data.lastModified());
            } catch (IOException e) {
                logger.error("关服落盘玩家 %s profile 数据失败：%s".formatted(data.playerName(), e));
            }
        }
        playerProfileCache.clear();
    }

    private record ProfileSaveJob(
            UUID uuid,
            String playerName,
            String currentProfileId,
            Map<String, PlayerSnapshot> profilesSnapshot,
            long lastModified
    ) {}
}
