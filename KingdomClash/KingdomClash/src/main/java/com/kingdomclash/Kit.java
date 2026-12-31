package com.kingdomclash;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

public enum Kit {
    KNIGHT("Knight", Material.IRON_SWORD, Material.IRON_SWORD, "Shield Bash", "Laungan Perang", "Benteng Diraja", 10, 18),
    ARCHER("Archer", Material.BOW, Material.STONE_SWORD, "Volley Shot", "Lompatan Undur", "Hujan Panah Langit", 8, 12),
    ASSASSIN("Assassin", Material.DIAMOND_SWORD, Material.DIAMOND_SWORD, "Shadow Blink", "Asap Kabur", "Bayang Maut", 10, 18),
    MAGE("Mage", Material.BLAZE_ROD, Material.BLAZE_ROD, "Arcane Fireball", "Nova Fros", "Letusan Meteor", 4, 14),
    HEALER("Healer", Material.EMERALD, Material.STICK, "Healing Wave", "Perisai Suci", "Cahaya Kebangkitan", 10, 16),
    BERSERKER("Berserker", Material.IRON_AXE, Material.IRON_AXE, "Bloodthirst Leap", "Raungan", "Amukan Perang", 9, 18),
    ENGINEER("Engineer", Material.CROSSBOW, Material.IRON_INGOT, "Barikade", "Jerat Sawang", "Menara Meriam", 10, 14);

    final String title, primary, secondary, ultimate;
    final Material icon, skillItem;
    final int primaryCd, secondaryCd;

    Kit(String title, Material icon, Material skillItem, String primary, String secondary, String ultimate, int cd1, int cd2) {
        this.title = title;
        this.icon = icon;
        this.skillItem = skillItem;
        this.primary = primary;
        this.secondary = secondary;
        this.ultimate = ultimate;
        this.primaryCd = cd1;
        this.secondaryCd = cd2;
    }

    void apply(Player p, PData d) {
        PlayerInventory inv = p.getInventory();
        inv.clear();
        inv.setArmorContents(null);
        p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));
        p.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(this == KNIGHT ? 30 : 20);
        p.setHealth(p.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue());
        p.setFoodLevel(20);
        p.setFireTicks(0);
        int t = d.weaponTier - 1;
        switch (this) {
            case KNIGHT -> {
                inv.addItem(item(Material.IRON_SWORD, "&fPedang Kesatria", Enchantment.SHARPNESS, t));
                inv.setItemInOffHand(item(Material.SHIELD, "&fPerisai Diraja", null, 0));
                armor(p, d, Material.IRON_HELMET, Material.DIAMOND_CHESTPLATE, Material.IRON_LEGGINGS, Material.DIAMOND_BOOTS, null);
            }
            case ARCHER -> {
                ItemStack bow = item(Material.BOW, "&aBusur Langit", Enchantment.POWER, 2 + t);
                bow.addUnsafeEnchantment(Enchantment.INFINITY, 1);
                inv.addItem(bow, item(Material.STONE_SWORD, "&aBelati", Enchantment.SHARPNESS, t));
                inv.setItem(9, new ItemStack(Material.ARROW));
                armor(p, d, Material.CHAINMAIL_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.CHAINMAIL_LEGGINGS, Material.CHAINMAIL_BOOTS, null);
            }
            case ASSASSIN -> {
                inv.addItem(item(Material.DIAMOND_SWORD, "&8Bilah Bayang", Enchantment.SHARPNESS, 2 + t));
                armor(p, d, Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS, Color.BLACK);
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 0));
            }
            case MAGE -> {
                inv.addItem(item(Material.BLAZE_ROD, "&5Tongkat Sihir", Enchantment.SHARPNESS, 1 + t));
                armor(p, d, Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS, Color.PURPLE);
            }
            case HEALER -> {
                inv.addItem(item(Material.STICK, "&dTongkat Penyembuh", Enchantment.SHARPNESS, 2 + t));
                for (int i = 0; i < 3; i++) {
                    ItemStack pot = new ItemStack(Material.SPLASH_POTION);
                    PotionMeta pm = (PotionMeta) pot.getItemMeta();
                    pm.setBasePotionType(PotionType.HEALING);
                    pot.setItemMeta(pm);
                    inv.addItem(pot);
                }
                armor(p, d, Material.GOLDEN_HELMET, Material.IRON_CHESTPLATE, Material.GOLDEN_LEGGINGS, Material.GOLDEN_BOOTS, null);
            }
            case BERSERKER -> {
                inv.addItem(item(Material.IRON_AXE, "&cKapak Amukan", Enchantment.SHARPNESS, 1 + t));
                armor(p, d, Material.LEATHER_HELMET, Material.IRON_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.IRON_BOOTS, null);
            }
            case ENGINEER -> {
                inv.addItem(item(Material.CROSSBOW, "&eBusur Silang", Enchantment.QUICK_CHARGE, t),
                        item(Material.IRON_INGOT, "&eSepana", null, 0),
                        item(Material.IRON_PICKAXE, "&eBeliung", Enchantment.SHARPNESS, t));
                inv.addItem(new ItemStack(Material.ARROW, 32));
                armor(p, d, Material.IRON_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.IRON_LEGGINGS, Material.LEATHER_BOOTS, null);
            }
        }
        inv.setHeldItemSlot(this == ENGINEER ? 1 : 0);
    }

    static ItemStack item(Material m, String name, Enchantment e, int level) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.setDisplayName(KingdomClash.c(name));
        meta.setUnbreakable(true);
        if (e != null && level > 0) meta.addEnchant(e, level, true);
        i.setItemMeta(meta);
        return i;
    }

    private static void armor(Player p, PData d, Material h, Material c, Material l, Material b, Color dye) {
        ItemStack[] set = {new ItemStack(b), new ItemStack(l), new ItemStack(c), new ItemStack(h)};
        for (int i = 0; i < set.length; i++) {
            ItemMeta meta = set[i].getItemMeta();
            meta.setUnbreakable(true);
            if (d.armorTier > 1) meta.addEnchant(Enchantment.PROTECTION, d.armorTier - 1, true);
            if (meta instanceof LeatherArmorMeta lm) {
                // Helmets without a kit dye show the team colour
                lm.setColor(dye != null ? dye : d.side == Side.RED ? Color.RED : Color.BLUE);
            }
            set[i].setItemMeta(meta);
        }
        p.getInventory().setArmorContents(set);
    }
}
