package com.kingdomclash;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Arrays;

public class Gui implements Listener {
    private static final class Menu implements InventoryHolder {
        final String type;
        Inventory inv;

        Menu(String type, int size, String title) {
            this.type = type;
            inv = Bukkit.createInventory(this, size, KingdomClash.c(title));
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final KingdomClash plugin;

    Gui(KingdomClash plugin) {
        this.plugin = plugin;
    }

    private static void set(Menu m, int slot, Material type, String name, String... lore) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(KingdomClash.c(name));
        meta.setLore(Arrays.stream(lore).map(KingdomClash::c).toList());
        item.setItemMeta(meta);
        m.inv.setItem(slot, item);
    }

    void openAdmin(Player p) {
        Game g = plugin.game;
        Menu m = new Menu("admin", 45, "&8Kingdom Clash Admin");
        for (int i = 0; i < 45; i++) {
            if (i < 9 || i >= 36 || i % 9 == 0 || i % 9 == 8)
                set(m, i, i % 2 == 0 ? Material.BLUE_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE, " ");
        }
        set(m, 10, Material.EMERALD_BLOCK, "&a&lMula Perlawanan");
        set(m, 11, Material.REDSTONE_BLOCK, "&c&lTamat Perlawanan");
        set(m, 13, Material.NETHER_STAR, "&6&lTukar Mod Permainan", "&7Semasa: &f" + g.mode.title);
        set(m, 15, Material.PLAYER_HEAD, "&b&lSaiz Pasukan", "&7" + g.teamSize + "v" + g.teamSize);
        set(m, 16, Material.GRASS_BLOCK, "&d&lBina Peta 250x250");
        set(m, 19, g.testMode ? Material.REDSTONE_TORCH : Material.LEVER, "&e&lMod Ujian Admin (1v1 / Solo)", g.testMode ? "&aON" : "&cOFF");
        set(m, 21, Material.DIAMOND_SWORD, "&b&lTukar Role Ujian (Instant Kit)");
        set(m, 23, Material.BLAZE_POWDER, "&6&lCaj Penuh Ultimate (100%)");
        set(m, 25, Material.EXPERIENCE_BOTTLE, "&a&lMax Upgrade & Shards");
        set(m, 28, Material.DRAGON_HEAD, "&5&lPanggil Boss Event");
        set(m, 30, Material.CHEST, "&e&lJatuhkan Supply Drop");
        set(m, 32, Material.ANVIL, "&a&lPulihkan Core & Kubu");
        set(m, 34, Material.BARRIER, "&4&lPadam Peta (Undo)");
        set(m, 38, Material.ARMOR_STAND, "&c&lSpawn Patung Ujian (Dummy)");
        set(m, 40, Material.COMPASS, "&f&lSet Lobi Utama");
        p.openInventory(m.inv);
    }

    void openKits(Player p, boolean instant) {
        Menu m = new Menu(instant ? "instant" : "kit", 9, "&8Pilih Kit");
        for (Kit k : Kit.values()) {
            set(m, k.ordinal() + 1, k.icon, "&e&l" + k.title, "&7Klik kanan: &f" + k.primary,
                    "&7Sneak + klik: &f" + k.secondary, "&7Q / F: &6" + k.ultimate);
        }
        p.openInventory(m.inv);
    }

    void openAltar(Player p, PData d) {
        Menu m = new Menu("altar", 9, "&8Altar Naik Taraf");
        set(m, 1, Material.IRON_SWORD, "&cSenjata Tier " + d.weaponTier, cost(d.weaponTier < 3, d.weaponTier * 100));
        set(m, 3, Material.IRON_CHESTPLATE, "&bPerisai Tier " + d.armorTier, cost(d.armorTier < 3, d.armorTier * 100));
        set(m, 5, Material.BLAZE_POWDER, "&6Kadar Ultimate +20%", cost(!d.ultRate, 150));
        set(m, 7, Material.CHEST, "&eTukar Kit", "&7Cooldown 30s");
        set(m, 8, Material.PRISMARINE_SHARD, "&fSerpihan Empayar: &b" + d.shards);
        p.openInventory(m.inv);
    }

    private static String cost(boolean available, int price) {
        return available ? "&7Harga: &b" + price : "&aMaksimum";
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != m.inv || !(e.getWhoClicked() instanceof Player p)) return;
        int slot = e.getSlot();
        // Act next tick: opening or closing inventories inside a click event is unsafe
        Bukkit.getScheduler().runTask(plugin, () -> {
            switch (m.type) {
                case "admin" -> admin(p, slot);
                case "kit", "instant" -> pickKit(p, slot, m.type.equals("instant"));
                case "altar" -> altar(p, slot);
                default -> { }
            }
        });
    }

    private void pickKit(Player p, int slot, boolean instant) {
        if (slot < 1 || slot > Kit.values().length) return;
        Game g = plugin.game;
        PData d = g.players.get(p.getUniqueId());
        if (d == null || instant && !p.hasPermission("kingdomclash.admin")) return;
        long now = System.currentTimeMillis();
        if (!instant && g.running) {
            if (now - d.lastSwap < 30000) {
                plugin.msg(p, "&cTunggu " + ((30000 - (now - d.lastSwap)) / 1000 + 1) + "s.");
                return;
            }
            if (d.respawning) return;
            d.lastSwap = now;
            d.ult = 0; // prevents charging on one kit and firing another
        }
        d.kit = Kit.values()[slot - 1];
        if (g.running && !d.respawning) d.kit.apply(p, d);
        p.closeInventory();
        plugin.msg(p, "Kit: &e" + d.kit.title);
    }

    private void altar(Player p, int slot) {
        Game g = plugin.game;
        PData d = g.players.get(p.getUniqueId());
        if (d == null || !g.running || d.respawning) return;
        if (slot == 7) { openKits(p, false); return; }
        if (slot == 1 && d.weaponTier < 3 && pay(p, d, d.weaponTier * 100)) d.weaponTier++;
        else if (slot == 3 && d.armorTier < 3 && pay(p, d, d.armorTier * 100)) d.armorTier++;
        else if (slot == 5 && !d.ultRate && pay(p, d, 150)) d.ultRate = true;
        else return;
        // Re-equip while keeping health, so the altar is not a free heal
        double health = p.getHealth();
        d.kit.apply(p, d);
        p.setHealth(Math.min(health, p.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue()));
        openAltar(p, d);
    }

    private boolean pay(Player p, PData d, int price) {
        if (d.shards < price) {
            plugin.msg(p, "&cSerpihan tidak mencukupi.");
            return false;
        }
        d.shards -= price;
        return true;
    }

    private void admin(Player p, int slot) {
        if (!p.hasPermission("kingdomclash.admin")) return;
        Game g = plugin.game;
        switch (slot) {
            case 10 -> { p.closeInventory(); plugin.admin(p, "start"); }
            case 11 -> { p.closeInventory(); plugin.admin(p, "stop"); }
            case 13 -> {
                if (g.running) { plugin.msg(p, "&cTidak boleh tukar mod semasa perlawanan."); return; }
                g.mode = Mode.values()[(g.mode.ordinal() + 1) % Mode.values().length];
                plugin.getConfig().set("mode", g.mode.name());
                plugin.saveConfig();
                openAdmin(p);
            }
            case 15 -> {
                if (g.running) return;
                g.teamSize = g.teamSize == 7 ? 8 : 7;
                plugin.getConfig().set("team-size", g.teamSize);
                plugin.saveConfig();
                openAdmin(p);
            }
            case 16 -> { p.closeInventory(); plugin.admin(p, "buildmap"); }
            case 19 -> { g.testMode = !g.testMode; openAdmin(p); }
            case 21 -> {
                if (!g.players.containsKey(p.getUniqueId()) && !g.join(p, null)) return;
                openKits(p, true);
            }
            case 23 -> {
                PData d = g.players.get(p.getUniqueId());
                if (d == null) return;
                d.ult = 100;
                d.cdPrimary = d.cdSecondary = d.lastSwap = 0;
            }
            case 25 -> {
                PData d = g.players.get(p.getUniqueId());
                if (d == null || !g.running) { plugin.msg(p, "Perlu berada dalam perlawanan."); return; }
                d.weaponTier = d.armorTier = 3;
                d.shards += 500;
                d.kit.apply(p, d);
            }
            case 28 -> { if (g.running) g.spawnBoss(); else plugin.msg(p, "Mulakan perlawanan dahulu."); }
            case 30 -> { if (g.running) g.supplyDrop(); else plugin.msg(p, "Mulakan perlawanan dahulu."); }
            case 32 -> { g.repair(); plugin.msg(p, "&aTeras dan kubu dipulihkan."); }
            case 34 -> { p.closeInventory(); plugin.admin(p, "undomap"); }
            case 38 -> dummy(p);
            case 40 -> plugin.admin(p, "setlobby");
            default -> { }
        }
    }

    private void dummy(Player p) {
        Game g = plugin.game;
        PData d = g.players.get(p.getUniqueId());
        if (d == null || !g.running) { plugin.msg(p, "Mulakan perlawanan dahulu."); return; }
        Zombie z = (Zombie) p.getWorld().spawnEntity(
                p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(3)), EntityType.ZOMBIE);
        z.setAI(false);
        z.setSilent(true);
        z.setAdult();
        z.setPersistent(false);
        z.getEquipment().clear();
        z.getEquipment().setHelmet(new ItemStack(d.side == Side.RED ? Material.BLUE_WOOL : Material.RED_WOOL));
        z.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(40);
        z.setHealth(40);
        z.setCustomName(KingdomClash.c(d.side.other().color + "Patung Ujian"));
        z.setCustomNameVisible(true);
        g.tags.put(z.getUniqueId(), new Game.Tag(d.side.other(), "dummy", null, 0));
    }
}
