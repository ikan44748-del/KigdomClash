package com.kingdomclash;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class Game implements Listener {
    record Tag(Side side, String type, UUID owner, long expires) { }
    record Dome(Side side, Location center, long expires) { }

    static final int CORE_MAX = 1000, GATE_MAX = 300;
    static final String[] POINTS = {"Menara Utara", "Jambatan Tengah", "Lembah Selatan"};
    static final String[] ICONS = {"U", "T", "S"};

    private final KingdomClash plugin;
    final Map<UUID, PData> players = new LinkedHashMap<>();
    final Map<UUID, Tag> tags = new HashMap<>();
    private final List<Dome> domes = new ArrayList<>();
    private final Map<Block, BlockData> tempBlocks = new HashMap<>();
    private final Random random = new Random();

    boolean running, testMode;
    Mode mode;
    int teamSize, elapsed;
    final int[] points = new int[2], coreHp = new int[2], gateHp = new int[2];
    private final int[] capture = new int[3];   // -100 blue .. +100 red
    private final Side[] owner = new Side[3];
    private LivingEntity boss;
    private int bossDeadAt = -1;
    private Block supply;
    private boolean skillHit;

    Game(KingdomClash plugin) {
        this.plugin = plugin;
        loadSettings();
    }

    void loadSettings() {
        teamSize = plugin.getConfig().getInt("team-size", 7) >= 8 ? 8 : 7;
        try {
            mode = Mode.valueOf(plugin.getConfig().getString("mode", "CLASSIC").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            mode = Mode.CLASSIC;
        }
    }

    // ---------------- join / leave / inventory snapshots ----------------

    private File snapshot(UUID id) {
        return new File(plugin.getDataFolder(), "snapshots/" + id + ".yml");
    }

    private boolean save(Player p) {
        File f = snapshot(p.getUniqueId());
        if (f.exists()) return true; // never overwrite an unrestored snapshot
        YamlConfiguration y = new YamlConfiguration();
        y.set("inv", Arrays.asList(p.getInventory().getContents()));
        y.set("loc", p.getLocation());
        y.set("mode", p.getGameMode().name());
        y.set("health", p.getHealth());
        y.set("maxhealth", p.getAttribute(Attribute.GENERIC_MAX_HEALTH).getBaseValue());
        y.set("food", p.getFoodLevel());
        y.set("level", p.getLevel());
        y.set("exp", p.getExp());
        try {
            y.save(f);
            return true;
        } catch (IOException e) {
            plugin.getLogger().severe("Cannot save inventory of " + p.getName() + ": " + e.getMessage());
            return false;
        }
    }

    void restore(Player p) {
        File f = snapshot(p.getUniqueId());
        if (!f.exists() || players.containsKey(p.getUniqueId())) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));
        p.setGlowing(false);
        p.setFireTicks(0);
        ItemStack[] inv = y.getList("inv", List.of()).toArray(new ItemStack[0]);
        p.getInventory().setContents(inv);
        p.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(y.getDouble("maxhealth", 20));
        p.setHealth(Math.max(1, Math.min(y.getDouble("health", 20), y.getDouble("maxhealth", 20))));
        p.setFoodLevel(y.getInt("food", 20));
        p.setLevel(y.getInt("level"));
        p.setExp((float) y.getDouble("exp"));
        p.setGameMode(GameMode.valueOf(y.getString("mode", "SURVIVAL")));
        Location l = y.getLocation("loc");
        if (l != null) p.teleport(l);
        p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        if (!f.delete()) plugin.getLogger().warning("Could not delete " + f);
    }

    private int count(Side s) {
        return (int) players.values().stream().filter(d -> d.side == s).count();
    }

    boolean join(Player p, Side want) {
        if (players.containsKey(p.getUniqueId())) {
            plugin.msg(p, "Anda sudah menyertai.");
            return true;
        }
        Side side = want != null ? want : count(Side.RED) <= count(Side.BLUE) ? Side.RED : Side.BLUE;
        if (count(side) >= teamSize) side = side.other();
        if (count(side) >= teamSize) {
            plugin.msg(p, "&cPasukan penuh.");
            return false;
        }
        if (!save(p)) return false;
        PData d = new PData(p.getUniqueId(), side);
        players.put(d.id, d);
        p.getInventory().clear();
        p.setGameMode(GameMode.ADVENTURE);
        Location lobby = plugin.getConfig().getLocation("lobby");
        if (running) spawn(p, d);
        else if (lobby != null) p.teleport(lobby);
        plugin.msg(p, "Anda menyertai " + side.color + side.title + "&f. Pilih kit: &e/kc kit");
        return true;
    }

    void leave(Player p) {
        if (players.remove(p.getUniqueId()) == null) return;
        showAll(p);
        restore(p);
        plugin.msg(p, "Anda keluar dari perlawanan.");
    }

    // ---------------- match flow ----------------

    Location loc(String key) {
        Location l = plugin.getConfig().getLocation("arena." + key);
        return l == null ? null : l.clone();
    }

    private String key(Side s) {
        return s.name().toLowerCase(Locale.ROOT);
    }

    void start(Player admin) {
        if (running) { plugin.msg(admin, "&cPerlawanan sedang berjalan."); return; }
        if (plugin.arena.busy() || !plugin.getConfig().getBoolean("arena.built")) {
            plugin.msg(admin, "&cBina peta dahulu: /kc buildmap");
            return;
        }
        if (testMode && players.isEmpty()) join(admin, null);
        if (!testMode && (count(Side.RED) == 0 || count(Side.BLUE) == 0)) {
            plugin.msg(admin, "&cKedua-dua pasukan perlukan pemain (atau hidupkan Mod Ujian).");
            return;
        }
        cleanup(); // leftovers if restarted during the end-of-match show
        running = true;
        elapsed = 0;
        bossDeadAt = -1;
        points[0] = points[1] = 0;
        repair();
        Arrays.fill(capture, 0);
        Arrays.fill(owner, null);
        for (int i = 0; i < 3; i++) plugin.arena.mark(i, null);
        for (PData d : players.values()) {
            d.resetMatch();
            Player p = Bukkit.getPlayer(d.id);
            if (p == null) continue;
            spawn(p, d);
            p.sendTitle(KingdomClash.c(d.side.color + "&l" + d.side.title), KingdomClash.c("&f" + mode.title), 10, 60, 10);
        }
    }

    void repair() {
        coreHp[0] = coreHp[1] = CORE_MAX;
        gateHp[0] = gateHp[1] = GATE_MAX;
        if (plugin.getConfig().getBoolean("arena.built")) {
            for (Side s : Side.values()) {
                plugin.arena.gate(s, mode == Mode.SIEGE);
                Location c = loc("core." + key(s));
                if (c != null) c.getBlock().setType(Material.BEACON);
            }
        }
    }

    void end(Side winner, String reason) {
        if (!running) return;
        running = false;
        if (winner == null) {
            int[] score = mode == Mode.SIEGE ? coreHp : points;
            winner = score[0] == score[1] ? null : score[0] > score[1] ? Side.RED : Side.BLUE;
        }
        String result = winner == null ? "&eSeri!" : winner.color + winner.title + " MENANG!";
        broadcast("&6&l=== PERLAWANAN TAMAT ===");
        broadcast(result + " &7(" + reason + ")");
        PData mvp = players.values().stream().max(Comparator.comparingDouble(PData::score)).orElse(null);
        for (PData d : players.values()) {
            Player p = Bukkit.getPlayer(d.id);
            if (p == null) continue;
            p.sendTitle(KingdomClash.c(result), "", 10, 60, 20);
            broadcast(d.side.color + p.getName() + " &7K:&f" + d.kills + " &7A:&f" + d.assists + " &7D:&f" + d.deaths
                    + " &7Kawal:&f" + d.captureSeconds + "s &7Objektif:&f" + (int) d.objectiveDamage + " &7Pulih:&f" + (int) d.healing);
        }
        if (mvp != null && Bukkit.getPlayer(mvp.id) != null) {
            Player p = Bukkit.getPlayer(mvp.id);
            broadcast("&6&lMVP Perlawanan: " + mvp.side.color + p.getName() + " &7(skor " + (int) mvp.score() + ")");
            p.sendTitle(KingdomClash.c("&6&lMVP PERLAWANAN"), KingdomClash.c("&eAnda wira hari ini!"), 10, 80, 20);
            for (int i = 0; i < 5; i++) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!p.isOnline()) return;
                    Firework fw = p.getWorld().spawn(p.getLocation().add(0, 2, 0), Firework.class);
                    var meta = fw.getFireworkMeta();
                    meta.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE)
                            .withColor(Color.YELLOW, Color.ORANGE).trail(true).build());
                    meta.setPower(1);
                    fw.setFireworkMeta(meta);
                    tags.put(fw.getUniqueId(), new Tag(null, "firework", null, System.currentTimeMillis() + 5000));
                }, i * 10L);
            }
        }
        // Give the firework show time before restoring everyone
        Bukkit.getScheduler().runTaskLater(plugin, this::releaseAll, 100L);
    }

    private void releaseAll() {
        if (running) return;
        cleanup();
        for (UUID id : new ArrayList<>(players.keySet())) {
            Player p = Bukkit.getPlayer(id);
            players.remove(id);
            if (p != null) {
                showAll(p);
                restore(p);
            }
        }
    }

    private void cleanup() {
        tags.keySet().forEach(id -> {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        });
        tags.clear();
        boss = null;
        domes.clear();
        tempBlocks.forEach((b, data) -> b.setBlockData(data, false));
        tempBlocks.clear();
        if (supply != null) supply.setType(Material.AIR);
        supply = null;
    }

    void shutdown() {
        running = false;
        releaseAll();
    }

    private void showAll(Player p) {
        if (!plugin.isEnabled()) return; // disabling a plugin already clears its hidden players
        for (Player other : Bukkit.getOnlinePlayers()) other.showPlayer(plugin, p);
    }

    void broadcast(String s) {
        Bukkit.broadcastMessage(KingdomClash.c(s));
    }

    void spawn(Player p, PData d) {
        d.respawning = false;
        showAll(p);
        p.setGlowing(false);
        p.setGameMode(GameMode.ADVENTURE);
        Location l = loc("spawn." + key(d.side));
        if (l != null) p.teleport(l);
        d.kit.apply(p, d);
    }

    void addPoints(Side s, int amount) {
        if (!running) return;
        points[s.ordinal()] += amount;
        if (mode != Mode.SIEGE && points[s.ordinal()] >= plugin.getConfig().getInt("points-to-win", 1000)) {
            end(s, "mencapai sasaran mata");
        }
    }

    // ---------------- ticking ----------------

    boolean active(Player p, PData d) {
        return p != null && !d.respawning && !p.isDead();
    }

    void fastTick() {
        long now = System.currentTimeMillis();
        domes.removeIf(dm -> dm.expires < now);
        for (Dome dm : domes) {
            for (int a = 0; a < 360; a += 20) {
                for (int b = 0; b <= 80; b += 20) {
                    double ya = Math.toRadians(a), pi = Math.toRadians(b);
                    dm.center.getWorld().spawnParticle(Particle.END_ROD, dm.center.clone()
                            .add(5 * Math.cos(pi) * Math.cos(ya), 5 * Math.sin(pi), 5 * Math.cos(pi) * Math.sin(ya)), 1, 0, 0, 0, 0);
                }
            }
            for (PData d : players.values()) {
                Player p = Bukkit.getPlayer(d.id);
                if (d.side == dm.side && active(p, d) && near(p.getLocation(), dm.center, 5)) effect(p, PotionEffectType.RESISTANCE, 30, 2);
            }
        }
        for (Iterator<Map.Entry<UUID, Tag>> it = tags.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            if (en.getValue().expires > 0 && en.getValue().expires < now) {
                Entity e = Bukkit.getEntity(en.getKey());
                if (e != null) e.remove();
                it.remove();
            }
        }
        if (!running) return;
        for (PData d : players.values()) {
            Player p = Bukkit.getPlayer(d.id);
            if (p == null) continue;
            p.setLevel((int) d.ult);
            p.setExp((float) Math.min(0.999, d.ult / 100));
            // arena boundary
            Location min = loc("min"), max = loc("max");
            Location l = p.getLocation();
            if (min != null && max != null && active(p, d) && (!l.getWorld().equals(min.getWorld())
                    || l.getX() < min.getX() || l.getX() > max.getX() + 1 || l.getZ() < min.getZ() || l.getZ() > max.getZ() + 1)) {
                p.teleport(loc("spawn." + key(d.side)));
            }
        }
    }

    static boolean near(Location a, Location b, double radius) {
        return b != null && a.getWorld().equals(b.getWorld()) && a.distanceSquared(b) <= radius * radius;
    }

    static void effect(LivingEntity e, PotionEffectType type, int ticks, int amplifier) {
        e.addPotionEffect(new PotionEffect(type, ticks, amplifier));
    }

    void secondTick() {
        if (!running) return;
        elapsed++;
        tickCapture();
        if (!running) return;
        for (PData d : players.values()) {
            Player p = Bukkit.getPlayer(d.id);
            if (active(p, d) && near(p.getLocation(), loc("fountain." + key(d.side)), 4)) {
                double max = p.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue();
                p.setHealth(Math.min(max, p.getHealth() + 2));
                p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 1);
            }
        }
        tickTurrets();
        tickBoss();
        tickSupply();
        if (mode == Mode.SIEGE && owner[1] != null && elapsed % 10 == 0) cannon(owner[1]);
        int limit = (mode == Mode.BOSSHUNT ? 12 : plugin.getConfig().getInt("match-minutes", 20)) * 60;
        if (elapsed >= limit) end(null, "masa tamat");
        updateBoards(Math.max(0, limit - elapsed));
    }

    private void tickCapture() {
        for (int i = 0; i < 3; i++) {
            Location at = loc("point." + i);
            if (at == null) continue;
            List<PData> here = new ArrayList<>();
            int net = 0;
            for (PData d : players.values()) {
                Player p = Bukkit.getPlayer(d.id);
                if (active(p, d) && near(p.getLocation(), at, 6)) {
                    here.add(d);
                    net += d.side == Side.RED ? 1 : -1;
                }
            }
            if (net != 0) capture[i] = Math.max(-100, Math.min(100, capture[i] + Math.max(-3, Math.min(3, net)) * 10));
            Side before = owner[i];
            if (capture[i] == 100) owner[i] = Side.RED;
            else if (capture[i] == -100) owner[i] = Side.BLUE;
            else if (before == Side.RED && capture[i] <= 0 || before == Side.BLUE && capture[i] >= 0) owner[i] = null;
            if (before != owner[i]) {
                plugin.arena.mark(i, owner[i]);
                if (owner[i] != null) {
                    broadcast(owner[i].color + owner[i].title + " &fmenawan &e" + POINTS[i]);
                    for (PData d : here) {
                        if (d.side != owner[i]) continue;
                        d.shards += 30;
                        d.charge(20);
                    }
                }
            }
            for (PData d : here) if (d.side == owner[i]) d.captureSeconds++;
            at.getWorld().spawnParticle(Particle.END_ROD, at.clone().add(0, 3, 0), 8, 0.2, 2, 0.2, 0);
        }
        for (Side s : Side.values()) {
            int held = (int) Arrays.stream(owner).filter(o -> o == s).count();
            if (mode == Mode.CLASSIC) addPoints(s, held * 5);
            if (mode == Mode.DOMINATION) addPoints(s, held == 3 ? 12 : held * 3);
        }
    }

    /** Siege mode: the holder of the central camp bombards the enemy gate. */
    private void cannon(Side s) {
        Side target = s.other();
        Location from = loc("point.1"), to = loc("gatecentre." + key(target));
        if (from == null || to == null || gateHp[target.ordinal()] <= 0) return;
        Vector step = to.toVector().subtract(from.toVector()).multiply(1.0 / 30);
        for (int i = 1; i <= 30; i++) {
            Location at = from.clone().add(step.clone().multiply(i)).add(0, Math.sin(Math.PI * i / 30) * 15, 0);
            Bukkit.getScheduler().runTaskLater(plugin, () -> at.getWorld().spawnParticle(Particle.LAVA, at, 6), i);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!running || gateHp[target.ordinal()] <= 0) return;
            to.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, to, 2);
            to.getWorld().playSound(to, Sound.ENTITY_GENERIC_EXPLODE, 3, 0.8f);
            gateHp[target.ordinal()] = Math.max(0, gateHp[target.ordinal()] - 50);
            if (gateHp[target.ordinal()] == 0) {
                plugin.arena.gate(target, false);
                broadcast("&c&lPintu kubu " + target.title + " telah roboh! Teras terdedah!");
            }
        }, 31);
    }

    // ---------------- boss ----------------

    void spawnBoss() {
        Location at = loc("boss");
        if (at == null || boss != null && boss.isValid()) return;
        EntityType type = plugin.getConfig().getString("boss-type", "WARDEN").equalsIgnoreCase("RAVAGER")
                ? EntityType.RAVAGER : EntityType.WARDEN;
        boss = (LivingEntity) at.getWorld().spawnEntity(at, type);
        double hp = plugin.getConfig().getDouble("boss-health", 600);
        boss.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(hp);
        boss.setHealth(hp);
        boss.setCustomName(KingdomClash.c("&5&lRaja Titan"));
        boss.setCustomNameVisible(true);
        boss.setPersistent(false);
        boss.setRemoveWhenFarAway(false);
        tags.put(boss.getUniqueId(), new Tag(null, "boss", null, 0));
        broadcast("&5&l☠ Raja Titan muncul di Jambatan Agung Tengah!");
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_SPAWN, 10, 0.7f);
    }

    private void tickBoss() {
        if (boss == null) {
            boolean due = mode == Mode.BOSSHUNT
                    ? (bossDeadAt < 0 ? elapsed == 30 : elapsed - bossDeadAt == 90)
                    : elapsed == 300;
            if (due) spawnBoss();
            return;
        }
        if (!boss.isValid()) {
            tags.remove(boss.getUniqueId());
            boss = null;
            bossDeadAt = elapsed;
            return;
        }
        Location home = loc("boss");
        if (home != null && !near(boss.getLocation(), home, 18)) boss.teleport(home);
        for (PData d : players.values()) {
            Player p = Bukkit.getPlayer(d.id);
            if (!active(p, d) || !near(p.getLocation(), boss.getLocation(), 14)) continue;
            if (boss instanceof Warden w) w.setAnger(p, 100);
            else if (boss instanceof Mob m) m.setTarget(p);
        }
    }

    private void killBoss(PData killer) {
        boss.remove();
        tags.remove(boss.getUniqueId());
        boss = null;
        bossDeadAt = elapsed;
        if (killer == null) return;
        Side s = killer.side;
        broadcast(s.color + s.title + " &6&lmenumbangkan Raja Titan!");
        for (PData d : players.values()) {
            Player p = Bukkit.getPlayer(d.id);
            if (d.side != s || !active(p, d)) continue;
            effect(p, PotionEffectType.STRENGTH, 900, 0);
            effect(p, PotionEffectType.SPEED, 900, 0);
        }
        addPoints(s, mode == Mode.BOSSHUNT ? 300 : 200);
    }

    // ---------------- supply drops ----------------

    void supplyDrop() {
        List<?> zones = plugin.getConfig().getList("arena.supply");
        if (zones == null || zones.isEmpty() || supply != null) return;
        Location at = (Location) zones.get(random.nextInt(zones.size()));
        supply = at.getBlock();
        supply.setType(Material.CHEST);
        broadcast("&e&lSupply Drop! &fX " + at.getBlockX() + ", Z " + at.getBlockZ());
        for (int y = 20; y > 0; y--) {
            Location l = at.clone().add(0.5, y, 0.5);
            Bukkit.getScheduler().runTaskLater(plugin, () -> l.getWorld().spawnParticle(Particle.CLOUD, l, 15, 1, 0.2, 1, 0), (20 - y) * 2L);
        }
    }

    private void tickSupply() {
        if (elapsed % 120 == 0) supplyDrop();
        if (supply != null) {
            supply.getWorld().spawnParticle(Particle.END_ROD, supply.getLocation().add(0.5, 12, 0.5), 60, 0.1, 6, 0.1, 0);
        }
    }

    private void claimSupply(Player p, PData d) {
        supply.setType(Material.AIR);
        supply = null;
        d.weaponTier = 3;
        d.kit.apply(p, d);
        p.getInventory().addItem(new ItemStack(Material.ENDER_PEARL, 2), new ItemStack(Material.GOLDEN_APPLE));
        for (PData mate : players.values()) {
            Player m = Bukkit.getPlayer(mate.id);
            if (mate.side != d.side || !active(m, mate)) continue;
            effect(m, PotionEffectType.SPEED, 300, 0);
            effect(m, PotionEffectType.REGENERATION, 200, 0);
        }
        broadcast(d.side.color + p.getName() + " &fmerampas Supply Drop!");
        addPoints(d.side, 100);
    }

    // ---------------- turrets ----------------

    private void tickTurrets() {
        for (var en : new ArrayList<>(tags.entrySet())) {
            Tag t = en.getValue();
            if (!t.type.equals("turret") || !(Bukkit.getEntity(en.getKey()) instanceof LivingEntity golem)) continue;
            LivingEntity target = enemies(t.side, golem.getLocation(), 16).stream()
                    .filter(golem::hasLineOfSight).findFirst().orElse(null);
            if (target == null) continue;
            Vector dir = target.getEyeLocation().subtract(golem.getEyeLocation()).toVector().normalize();
            SmallFireball f = golem.launchProjectile(SmallFireball.class, dir);
            f.setDirection(dir);
            f.setIsIncendiary(false);
            tags.put(f.getUniqueId(), new Tag(t.side, "shot", t.owner, System.currentTimeMillis() + 3000));
        }
    }

    // ---------------- combat ----------------

    Side sideOf(Entity e) {
        if (e == null) return null;
        PData d = players.get(e.getUniqueId());
        if (d != null) return d.side;
        Tag t = tags.get(e.getUniqueId());
        return t == null ? null : t.side;
    }

    /** Living enemies of a side (players, dummies, turrets, boss), nearest first. */
    List<LivingEntity> enemies(Side side, Location at, double radius) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : at.getWorld().getLivingEntities()) {
            if (!near(e.getLocation(), at, radius)) continue;
            PData d = players.get(e.getUniqueId());
            Tag t = tags.get(e.getUniqueId());
            if (d != null && d.side != side && !d.respawning) out.add(e);
            else if (t != null && t.side != side && (t.type.equals("boss") || t.type.equals("dummy") || t.type.equals("turret"))) out.add(e);
        }
        out.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(at)));
        return out;
    }

    void skillDamage(LivingEntity target, double amount, Player by) {
        skillHit = true;
        target.setNoDamageTicks(0);
        target.damage(amount, by);
        skillHit = false;
    }

    private Player attackerOf(Entity damager) {
        Tag t = tags.get(damager.getUniqueId());
        if (t != null && t.owner != null) return Bukkit.getPlayer(t.owner);
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity(), damager = e.getDamager();
        Tag shot = tags.get(damager.getUniqueId());
        if (shot != null && shot.type.equals("firework")) { e.setCancelled(true); return; }
        Player by = attackerOf(damager);
        PData a = by == null ? null : players.get(by.getUniqueId());
        PData v = players.get(victim.getUniqueId());
        if (a == null) {
            if (by != null && v != null) e.setCancelled(true); // outsiders cannot hurt players in a match
            return;
        }
        Side vs = sideOf(victim);
        if (!running || vs == a.side || v == null && !tags.containsKey(victim.getUniqueId())) {
            e.setCancelled(true);
            return;
        }
        if (damager instanceof Projectile && v != null && domes.stream().anyMatch(dm -> dm.side == v.side && near(victim.getLocation(), dm.center, 5))) {
            e.setCancelled(true);
            return;
        }
        if (shot != null) {
            switch (shot.type) {
                case "shot" -> e.setDamage(4);
                case "fireball" -> e.setDamage(7);
                case "rain" -> e.setDamage(5);
                default -> { }
            }
        }
        if (damager.equals(by) && !skillHit) {
            long now = System.currentTimeMillis();
            if (a.kit == Kit.BERSERKER) {
                double max = by.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue();
                e.setDamage(e.getDamage() * (1 + (1 - by.getHealth() / max) * 0.5));
                if (now < a.rageUntil) by.setHealth(Math.min(max, by.getHealth() + e.getFinalDamage() * 0.3));
            }
            if (a.strikeReady && now < a.strikeUntil) {
                e.setDamage(e.getDamage() + 8);
                a.strikeReady = false;
                showAll(by);
                by.removePotionEffect(PotionEffectType.INVISIBILITY);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        Entity victim = e.getEntity();
        Player by = e instanceof EntityDamageByEntityEvent h ? attackerOf(h.getDamager()) : null;
        PData a = by == null ? null : players.get(by.getUniqueId());
        PData v = players.get(victim.getUniqueId());
        Tag tag = tags.get(victim.getUniqueId());

        if (tag != null) {
            if (a == null) { e.setCancelled(true); return; } // lava, heat, fall
            double dealt = Math.min(e.getFinalDamage(), ((LivingEntity) victim).getHealth());
            a.charge(dealt * 1.5);
            if (tag.type.equals("boss")) {
                a.objectiveDamage += dealt;
                if (mode == Mode.BOSSHUNT) addPoints(a.side, (int) Math.round(dealt / 2));
                if (boss != null && ((LivingEntity) victim).getHealth() - e.getFinalDamage() <= 0) {
                    e.setCancelled(true);
                    killBoss(a);
                }
            } else if (tag.type.equals("dummy") && ((LivingEntity) victim).getHealth() - e.getFinalDamage() <= 0) {
                e.setCancelled(true);
                ((LivingEntity) victim).setHealth(40);
                plugin.msg(by, "Patung ujian ditumbangkan.");
            }
            return;
        }
        if (v == null) return;
        Player p = (Player) victim;
        if (!running || v.respawning) { e.setCancelled(true); return; }
        if (a != null && a != v) {
            v.attackers.put(a.id, System.currentTimeMillis());
            a.charge(e.getFinalDamage() * 1.5);
        }
        if (p.getHealth() - e.getFinalDamage() <= 0 || e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            die(p, v, a);
        }
    }

    private void die(Player p, PData v, PData killer) {
        long now = System.currentTimeMillis();
        if (killer == null || killer == v) {
            killer = v.attackers.entrySet().stream().filter(x -> now - x.getValue() < 10000)
                    .max(Map.Entry.comparingByValue()).map(x -> players.get(x.getKey())).orElse(null);
        }
        v.deaths++;
        v.streak = 0;
        v.respawning = true;
        v.strikeReady = false;
        Player kp = killer == null ? null : Bukkit.getPlayer(killer.id);
        for (var en : v.attackers.entrySet()) {
            PData helper = players.get(en.getKey());
            if (helper == null || helper == killer || helper.side == v.side || now - en.getValue() > 10000) continue;
            helper.assists++;
            helper.shards += 20;
        }
        v.attackers.clear();
        broadcast(v.side.color + p.getName() + " &7ditumbangkan" + (kp == null ? "" : " oleh " + killer.side.color + kp.getName()));
        p.setGlowing(false);
        p.setFireTicks(0);
        p.setGameMode(GameMode.SPECTATOR);
        p.setHealth(p.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue());
        Location home = loc("spawn." + key(v.side));
        if (home != null) p.teleport(home.clone().add(0, 6, 0));
        p.sendTitle(KingdomClash.c("&cAnda tumbang"), "Kembali dalam 5 saat", 5, 80, 5);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (running && players.get(v.id) == v && p.isOnline()) spawn(p, v);
        }, 100L);
        if (kp != null) reward(kp, killer);
    }

    private void reward(Player p, PData d) {
        d.kills++;
        d.streak++;
        d.shards += 50;
        d.charge(25);
        if (d.kit == Kit.ASSASSIN) d.cdPrimary = d.cdSecondary = 0;
        int bonus = 0;
        if (d.streak == 3) {
            effect(p, PotionEffectType.SPEED, 100, 1);
            p.sendTitle(KingdomClash.c("&eGanas!"), "", 5, 30, 5);
            bonus = 25;
        } else if (d.streak == 5) {
            broadcast("&6&l" + p.getName() + " Tidak Terkalahkan!");
            p.getInventory().addItem(new ItemStack(Material.GOLDEN_APPLE));
            bonus = 50;
        } else if (d.streak >= 8) {
            p.setGlowing(true);
            if (d.streak == 8) {
                broadcast("&4&l" + p.getName() + " Dewa Peperangan! &cKepalanya kini diburu!");
                bonus = 100;
            }
        }
        addPoints(d.side, bonus + (mode == Mode.CLASSIC ? 10 : 0));
    }

    // ---------------- interaction ----------------

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        PData d = players.get(p.getUniqueId());
        if (d == null) return;
        if (!running || d.respawning) return;
        Block b = e.getClickedBlock();
        Action act = e.getAction();
        if (b != null && act == Action.LEFT_CLICK_BLOCK) hitCore(p, d, b);
        if (e.getHand() != EquipmentSlot.HAND) return;
        boolean right = act == Action.RIGHT_CLICK_AIR || act == Action.RIGHT_CLICK_BLOCK;
        if (!right) return;
        if (b != null && b.getType() == Material.LODESTONE) {
            e.setCancelled(true);
            if (near(b.getLocation(), loc("altar." + key(d.side)), 2)) plugin.gui.openAltar(p, d);
            return;
        }
        if (b != null && b.getType() == Material.CHEST) {
            e.setCancelled(true);
            if (b.equals(supply)) claimSupply(p, d);
            return;
        }
        if (p.getInventory().getItemInMainHand().getType() == d.kit.skillItem) Skills.use(plugin, p, d, p.isSneaking());
    }

    private void hitCore(Player p, PData d, Block b) {
        Side target = d.side.other();
        Location c = loc("core." + key(target));
        int i = target.ordinal();
        long now = System.currentTimeMillis();
        if (c == null || !b.equals(c.getBlock()) || coreHp[i] <= 0 || now - d.lastCoreHit < 500) return;
        if (mode == Mode.SIEGE && gateHp[i] > 0) {
            p.sendActionBar(KingdomClash.c("&cTeras dilindungi! Robohkan pintu dengan menawan Kem Pengepungan."));
            return;
        }
        d.lastCoreHit = now;
        int dmg = Math.min(coreHp[i], 4 + d.weaponTier);
        coreHp[i] -= dmg;
        d.objectiveDamage += dmg;
        d.charge(dmg);
        b.getWorld().playSound(b.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.6f, 1.6f);
        p.sendActionBar(KingdomClash.c(target.color + "Teras: " + coreHp[i] + " HP"));
        if (mode == Mode.CLASSIC) addPoints(d.side, 2);
        if (coreHp[i] == 0 && running) {
            broadcast("&4&lTeras " + target.title + " telah musnah!");
            if (mode == Mode.SIEGE) end(d.side, "teras musuh dimusnahkan");
            else addPoints(d.side, 200);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        PData d = players.get(e.getPlayer().getUniqueId());
        if (d == null) return;
        e.setCancelled(true);
        if (running && !d.respawning) Skills.ultimate(plugin, e.getPlayer(), d);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        PData d = players.get(e.getPlayer().getUniqueId());
        if (d == null) return;
        e.setCancelled(true);
        if (running && !d.respawning) Skills.ultimate(plugin, e.getPlayer(), d);
    }

    void barricade(Block b, Material m, int seconds) {
        if (!b.getType().isAir()) return;
        tempBlocks.putIfAbsent(b, b.getBlockData());
        b.setType(m);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            BlockData old = tempBlocks.remove(b);
            if (old != null) b.setBlockData(old, false);
        }, seconds * 20L);
    }

    void dome(Side side, Location center) {
        domes.add(new Dome(side, center.clone(), System.currentTimeMillis() + 6000));
    }

    // ---------------- protection & housekeeping ----------------

    private boolean inArena(Location l) {
        Location min = loc("min"), max = loc("max");
        return min != null && max != null && l.getWorld().equals(min.getWorld())
                && l.getBlockX() >= min.getBlockX() && l.getBlockX() <= max.getBlockX()
                && l.getBlockZ() >= min.getBlockZ() && l.getBlockZ() <= max.getBlockZ();
    }

    private boolean locked(Player p, Block b) {
        return players.containsKey(p.getUniqueId()) || inArena(b.getLocation()) && !p.hasPermission("kingdomclash.admin");
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (locked(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (locked(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        if (inArena(e.getLocation())) e.blockList().clear();
    }

    @EventHandler
    public void onIgnite(BlockIgniteEvent e) {
        if (running && inArena(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL && inArena(e.getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onEntityDeath(EntityDeathEvent e) {
        if (tags.containsKey(e.getEntity().getUniqueId())) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
    }

    @EventHandler
    public void onSplash(PotionSplashEvent e) {
        if (!(e.getPotion().getShooter() instanceof Player p)) return;
        PData a = players.get(p.getUniqueId());
        if (a == null) return;
        for (LivingEntity t : e.getAffectedEntities()) {
            if (sideOf(t) != a.side) e.setIntensity(t, 0);
            else if (!t.equals(p)) a.healing += 4 * e.getIntensity(t);
        }
    }

    @EventHandler
    public void onLand(ProjectileHitEvent e) {
        Tag t = tags.get(e.getEntity().getUniqueId());
        if (t != null && t.type.equals("rain")) Bukkit.getScheduler().runTask(plugin, () -> e.getEntity().remove());
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        if (players.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onArmor(InventoryClickEvent e) {
        if (players.containsKey(e.getWhoClicked().getUniqueId()) && e.getSlotType() == InventoryType.SlotType.ARMOR) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        leave(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        restore(e.getPlayer());
        for (PData d : players.values()) {
            Player hidden = Bukkit.getPlayer(d.id);
            if (hidden != null && d.strikeReady && d.side != null) e.getPlayer().hidePlayer(plugin, hidden);
        }
    }

    // ---------------- scoreboard ----------------

    private void updateBoards(int left) {
        if (!running) return;
        for (PData d : players.values()) {
            Player p = Bukkit.getPlayer(d.id);
            if (p == null) continue;
            Scoreboard sb = p.getScoreboard();
            if (sb.getObjective("kc") == null) {
                sb = Bukkit.getScoreboardManager().getNewScoreboard();
                Objective o = sb.registerNewObjective("kc", Criteria.DUMMY, KingdomClash.c("&6&lKINGDOM CLASH"));
                o.setDisplaySlot(DisplaySlot.SIDEBAR);
                for (int i = 0; i < 9; i++) {
                    String entry = ChatColor.values()[i].toString() + ChatColor.RESET;
                    sb.registerNewTeam("line" + i).addEntry(entry);
                    o.getScore(entry).setScore(9 - i);
                }
                for (Side s : Side.values()) {
                    var team = sb.registerNewTeam(s.name());
                    team.setColor(s == Side.RED ? ChatColor.RED : ChatColor.BLUE);
                }
                p.setScoreboard(sb);
            }
            for (PData other : players.values()) {
                Player op = Bukkit.getPlayer(other.id);
                if (op != null) sb.getTeam(other.side.name()).addEntry(op.getName());
            }
            StringBuilder icons = new StringBuilder();
            for (int i = 0; i < 3; i++) icons.append(owner[i] == null ? "&f" : owner[i].color).append('[').append(ICONS[i]).append("] ");
            String[] lines = {
                    "&eMod: &f" + mode.title,
                    "&eMasa: &f" + String.format("%02d:%02d", left / 60, left % 60),
                    "&cMerah: &f" + points[0] + " mata",
                    "&c Teras: &f" + coreHp[0] + (mode == Mode.SIEGE ? " &7Pintu " + gateHp[0] : ""),
                    "&9Biru: &f" + points[1] + " mata",
                    "&9 Teras: &f" + coreHp[1] + (mode == Mode.SIEGE ? " &7Pintu " + gateHp[1] : ""),
                    icons.toString(),
                    "&eKit: &f" + d.kit.title + " &b" + (int) d.ult + "%",
                    "&eStreak: &f" + d.streak + " &7Serpihan " + d.shards
            };
            for (int i = 0; i < lines.length; i++) sb.getTeam("line" + i).setPrefix(KingdomClash.c(lines[i]));
        }
    }
}
