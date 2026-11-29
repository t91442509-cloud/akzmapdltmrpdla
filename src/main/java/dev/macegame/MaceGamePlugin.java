package dev.macegame;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.generator.structure.Structure;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.StructureSearchResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class MaceGamePlugin extends JavaPlugin implements Listener, TabExecutor {

    private boolean running = false;
    private UUID holder = null;
    private String holderName = null;
    private BossBar bar = null;
    private long startFullTime = 0L;
    private BukkitTask mainTask = null;
    private BukkitTask compassTask = null;
    private NamespacedKey compassKey;

    private final Set<UUID> kitGiven = new HashSet<>();
    private final Map<UUID, Long> frozenUntil = new HashMap<>();
    private final Map<UUID, Location> lastSearch = new HashMap<>();

    // ------------------------------------------------------------------
    // 생명주기
    // ------------------------------------------------------------------

    @Override
    public void onEnable() {
        saveDefaultConfig();
        compassKey = new NamespacedKey(this, "game_compass");
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("game") != null) {
            getCommand("game").setExecutor(this);
            getCommand("game").setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        stopGame();
    }

    // ------------------------------------------------------------------
    // 명령어
    // ------------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 1) {
            return false;
        }
        switch (args[0].toLowerCase()) {
            case "start" -> {
                if (running) {
                    sender.sendMessage(Component.text("이미 게임이 진행 중입니다.", NamedTextColor.RED));
                } else {
                    startGame();
                }
            }
            case "stop" -> {
                if (!running) {
                    sender.sendMessage(Component.text("진행 중인 게임이 없습니다.", NamedTextColor.RED));
                } else {
                    stopGame();
                    Bukkit.broadcast(Component.text("게임이 중단되었습니다.", NamedTextColor.YELLOW));
                }
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("start", "stop")) {
                if (s.startsWith(args[0].toLowerCase())) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // 게임 진행
    // ------------------------------------------------------------------

    private void startGame() {
        running = true;
        holder = null;
        holderName = null;
        kitGiven.clear();
        lastSearch.clear();

        World overworld = Bukkit.getWorlds().get(0);
        startFullTime = overworld.getFullTime();

        bar = BossBar.bossBar(noHolderText(), 0f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(bar);
            giveKit(p);
        }

        Bukkit.broadcast(Component.text("철퇴 쟁탈 게임이 시작되었습니다! 나침판을 따라 구리 던전으로 가세요.", NamedTextColor.GOLD));

        mainTask = Bukkit.getScheduler().runTaskTimer(this, this::mainTick, 20L, 20L);
        compassTask = Bukkit.getScheduler().runTaskTimer(this, this::updateCompasses, 1L, 100L);
    }

    private void stopGame() {
        running = false;
        if (mainTask != null) {
            mainTask.cancel();
            mainTask = null;
        }
        if (compassTask != null) {
            compassTask.cancel();
            compassTask = null;
        }
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bar);
            }
            bar = null;
        }
        holder = null;
        holderName = null;
    }

    private long winTicks() {
        long days = Math.max(1L, getConfig().getLong("win-after-days", 7L));
        return days * 24000L;
    }

    private void mainTick() {
        if (!running) {
            return;
        }
        scanMace();

        World overworld = Bukkit.getWorlds().get(0);
        long elapsed = overworld.getFullTime() - startFullTime;
        long total = winTicks();
        double progress = Math.max(0.0, Math.min(1.0, (double) elapsed / (double) total));
        if (bar != null) {
            bar.progress((float) progress);
        }
        if (elapsed >= total) {
            finishGame();
        }
    }

    private void finishGame() {
        Component result;
        if (holder == null) {
            result = Component.text("철퇴를 가진 사람이 없어 무승부입니다!", NamedTextColor.YELLOW);
        } else {
            result = Component.text(holderName + "님이 철퇴를 지켜내 승리했습니다!", NamedTextColor.GOLD);
        }
        Title title = Title.title(Component.text("게임 종료", NamedTextColor.RED), result);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
        }
        Bukkit.broadcast(result);
        stopGame();
    }

    // ------------------------------------------------------------------
    // 시작 키트 (나침판 + 불길한 병)
    // ------------------------------------------------------------------

    private ItemStack makeCompass() {
        ItemStack item = new ItemStack(Material.COMPASS);
        CompassMeta meta = (CompassMeta) item.getItemMeta();
        meta.displayName(Component.text("구리 던전 나침판", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(compassKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private void giveKit(Player p) {
        if (!kitGiven.add(p.getUniqueId())) {
            return;
        }
        ItemStack bottle = new ItemStack(Material.OMINOUS_BOTTLE, 1);
        for (ItemStack left : p.getInventory().addItem(makeCompass(), bottle).values()) {
            p.getWorld().dropItem(p.getLocation(), left);
        }
    }

    private void updateCompasses() {
        if (!running) {
            return;
        }
        int radius = getConfig().getInt("compass-search-radius-chunks", 64);
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (w.getEnvironment() != World.Environment.NORMAL) {
                continue;
            }
            Location now = p.getLocation();
            Location last = lastSearch.get(p.getUniqueId());
            if (last != null && last.getWorld() == w && last.distanceSquared(now) < 48.0 * 48.0) {
                continue;
            }
            lastSearch.put(p.getUniqueId(), now);

            StructureSearchResult result = w.locateNearestStructure(now, Structure.TRIAL_CHAMBERS, radius, false);
            if (result == null) {
                continue;
            }
            pointCompasses(p, result.getLocation());
        }
    }

    private void pointCompasses(Player p, Location target) {
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item == null || item.getType() != Material.COMPASS) {
                continue;
            }
            if (!(item.getItemMeta() instanceof CompassMeta meta)) {
                continue;
            }
            if (!meta.getPersistentDataContainer().has(compassKey, PersistentDataType.BYTE)) {
                continue;
            }
            meta.setLodestone(target);
            meta.setLodestoneTracked(false);
            item.setItemMeta(meta);
            p.getInventory().setItem(i, item);
        }
    }

    // ------------------------------------------------------------------
    // 철퇴 소유 관리
    // ------------------------------------------------------------------

    private Component noHolderText() {
        return Component.text("철퇴를 얻은 사람이 없습니다!");
    }

    private void setHolder(UUID id, String name) {
        holder = id;
        holderName = name;
        if (bar != null) {
            if (id == null) {
                bar.name(noHolderText());
            } else {
                bar.name(Component.text(name + "이 철퇴를 소유하고 있습니다!"));
            }
        }
    }

    private boolean hasMace(Player p) {
        for (ItemStack item : p.getInventory().getContents()) {
            if (item != null && item.getType() == Material.MACE) {
                return true;
            }
        }
        return false;
    }

    private List<ItemStack> removeMaces(Player p) {
        List<ItemStack> removed = new ArrayList<>();
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() == Material.MACE) {
                removed.add(item.clone());
                p.getInventory().setItem(i, null);
            }
        }
        return removed;
    }

    private void scanMace() {
        if (holder != null) {
            Player holderPlayer = Bukkit.getPlayer(holder);
            if (holderPlayer != null && !hasMace(holderPlayer)) {
                setHolder(null, null);
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!hasMace(p)) {
                continue;
            }
            if (holder == null) {
                setHolder(p.getUniqueId(), p.getName());
            } else if (!holder.equals(p.getUniqueId())) {
                removeMaces(p);
                p.sendMessage(Component.text("철퇴는 이미 다른 사람이 소유하고 있습니다!", NamedTextColor.RED));
            }
        }
    }

    private void dropGlowingMace(Location loc, ItemStack mace) {
        loc.getWorld().dropItem(loc, mace, dropped -> {
            dropped.setGlowing(true);
            dropped.setUnlimitedLifetime(true);
            dropped.setInvulnerable(true);
            dropped.setPickupDelay(40);
        });
    }

    // ------------------------------------------------------------------
    // 이벤트: 접속
    // ------------------------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (!running || bar == null) {
            return;
        }
        e.getPlayer().showBossBar(bar);
        giveKit(e.getPlayer());
    }

    // ------------------------------------------------------------------
    // 이벤트: 철퇴 단독 소유
    // ------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!running) {
            return;
        }
        if (!(e.getEntity() instanceof Player p)) {
            return;
        }
        if (e.getItem().getItemStack().getType() != Material.MACE) {
            return;
        }
        if (holder != null && !holder.equals(p.getUniqueId())) {
            e.setCancelled(true);
            return;
        }
        if (holder == null) {
            setHolder(p.getUniqueId(), p.getName());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopperPickup(InventoryPickupItemEvent e) {
        if (running && e.getItem().getItemStack().getType() == Material.MACE) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent e) {
        if (!running || holder == null) {
            return;
        }
        if (!(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        if (p.getUniqueId().equals(holder)) {
            return;
        }
        ItemStack current = e.getCurrentItem();
        if (current != null && current.getType() == Material.MACE) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (!running) {
            return;
        }
        if (e.getItemDrop().getItemStack().getType() != Material.MACE) {
            return;
        }
        if (e.getPlayer().getUniqueId().equals(holder)) {
            setHolder(null, null);
        }
    }

    // ------------------------------------------------------------------
    // 이벤트: 죽음 (아이템 유지 / 철퇴 드롭 / 황금사과 / 이동 불가)
    // ------------------------------------------------------------------

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Location loc = p.getLocation();

        e.setKeepInventory(true);
        e.getDrops().clear();

        if (running) {
            List<ItemStack> maces = removeMaces(p);
            for (ItemStack mace : maces) {
                dropGlowingMace(loc, mace);
            }
            if (p.getUniqueId().equals(holder)) {
                setHolder(null, null);
            }
        }

        Vector dir = loc.getDirection().setY(0);
        if (dir.lengthSquared() < 1.0E-6) {
            dir = new Vector(0, 0, 1);
        }
        Location appleLoc = loc.clone().add(dir.normalize().multiply(1.2)).add(0, 0.3, 0);
        loc.getWorld().dropItem(appleLoc, new ItemStack(Material.GOLDEN_APPLE), apple ->
                apple.setVelocity(new Vector(0, 0.1, 0)));
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        int secs = Math.max(0, getConfig().getInt("freeze-seconds", 60));
        if (secs == 0) {
            return;
        }
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        frozenUntil.put(id, System.currentTimeMillis() + secs * 1000L);
        p.sendMessage(Component.text("부활했습니다! " + secs + "초 동안 움직일 수 없습니다.", NamedTextColor.RED));

        Bukkit.getScheduler().runTaskLater(this, () -> {
            Long until = frozenUntil.get(id);
            if (until != null && System.currentTimeMillis() >= until) {
                frozenUntil.remove(id);
                Player q = Bukkit.getPlayer(id);
                if (q != null) {
                    q.sendMessage(Component.text("이제 움직일 수 있습니다!", NamedTextColor.GREEN));
                }
            }
        }, secs * 20L + 2L);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (frozenUntil.isEmpty()) {
            return;
        }
        UUID id = e.getPlayer().getUniqueId();
        Long until = frozenUntil.get(id);
        if (until == null) {
            return;
        }
        if (System.currentTimeMillis() >= until) {
            frozenUntil.remove(id);
            return;
        }
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) {
            return;
        }
        if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY()) {
            return;
        }
        Location fixed = to.clone();
        fixed.setX(from.getX());
        fixed.setZ(from.getZ());
        if (fixed.getY() > from.getY()) {
            fixed.setY(from.getY());
        }
        e.setTo(fixed);
    }

    // ------------------------------------------------------------------
    // 이벤트: 경험치 5배 / 브리즈 막대기 증가
    // ------------------------------------------------------------------

    @EventHandler
    public void onExp(PlayerExpChangeEvent e) {
        int mult = Math.max(1, getConfig().getInt("xp-multiplier", 5));
        e.setAmount(e.getAmount() * mult);
    }

    @EventHandler
    public void onBreezeDeath(EntityDeathEvent e) {
        if (e.getEntityType() != EntityType.BREEZE) {
            return;
        }
        int mult = Math.max(1, getConfig().getInt("breeze-rod-multiplier", 3));
        for (ItemStack drop : e.getDrops()) {
            if (drop.getType() == Material.BREEZE_ROD) {
                drop.setAmount(Math.min(drop.getMaxStackSize(), drop.getAmount() * mult));
            }
        }
    }
}
