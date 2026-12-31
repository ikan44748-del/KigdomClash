package com.kingdomclash;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Random;

final class Skills {
    private static final Random RANDOM = new Random();

    private Skills() { }

    static void use(KingdomClash plugin, Player p, PData d, boolean secondary) {
        long now = System.currentTimeMillis();
        long ready = secondary ? d.cdSecondary : d.cdPrimary;
        String name = secondary ? d.kit.secondary : d.kit.primary;
        if (now < ready) {
            p.sendActionBar(KingdomClash.c("&c" + name + ": " + ((ready - now) / 1000 + 1) + "s"));
            return;
        }
        if (!(secondary ? secondary(plugin, p, d) : primary(plugin, p, d))) {
            p.sendActionBar(KingdomClash.c("&cTiada sasaran."));
            return;
        }
        long next = now + (secondary ? d.kit.secondaryCd : d.kit.primaryCd) * 1000L;
        if (secondary) d.cdSecondary = next;
        else d.cdPrimary = next;
        p.sendActionBar(KingdomClash.c("&a" + name + "!"));
    }

    private static boolean primary(KingdomClash plugin, Player p, PData d) {
        Game g = plugin.game;
        Location at = p.getLocation();
        Vector look = at.getDirection();
        switch (d.kit) {
            case KNIGHT -> {
                List<LivingEntity> targets = g.enemies(d.side, at, 4);
                if (targets.isEmpty()) return false;
                for (LivingEntity t : targets) {
                    g.skillDamage(t, 4, p);
                    if (!g.players.containsKey(t.getUniqueId())) continue;
                    t.setVelocity(look.clone().setY(0).normalize().multiply(1.1).setY(0.4));
                    Game.effect(t, PotionEffectType.SLOWNESS, 30, 4);
                }
                p.getWorld().playSound(at, Sound.ITEM_SHIELD_BLOCK, 1, 0.6f);
            }
            case ARCHER -> {
                for (int angle = -10; angle <= 10; angle += 10) {
                    Arrow a = p.launchProjectile(Arrow.class, look.clone().rotateAroundY(Math.toRadians(angle)).multiply(2.5));
                    a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                    g.tags.put(a.getUniqueId(), new Game.Tag(d.side, "rain", d.id, System.currentTimeMillis() + 5000));
                }
                p.getWorld().playSound(at, Sound.ENTITY_ARROW_SHOOT, 1, 1);
            }
            case ASSASSIN -> {
                List<LivingEntity> targets = g.enemies(d.side, at, 8);
                if (targets.isEmpty()) return false;
                LivingEntity t = targets.get(0);
                Location behind = t.getLocation().subtract(t.getLocation().getDirection().setY(0).normalize().multiply(1.5));
                if (!behind.getBlock().isPassable() || !behind.clone().add(0, 1, 0).getBlock().isPassable()) behind = t.getLocation();
                behind.setDirection(t.getLocation().toVector().subtract(behind.toVector()));
                p.teleport(behind);
                p.getWorld().playSound(behind, Sound.ENTITY_ENDERMAN_TELEPORT, 1, 1.4f);
            }
            case MAGE -> {
                SmallFireball f = p.launchProjectile(SmallFireball.class, look);
                f.setDirection(look);
                f.setIsIncendiary(false);
                g.tags.put(f.getUniqueId(), new Game.Tag(d.side, "fireball", d.id, System.currentTimeMillis() + 4000));
                p.getWorld().playSound(at, Sound.ENTITY_BLAZE_SHOOT, 1, 1);
            }
            case HEALER -> {
                for (PData mate : g.players.values()) {
                    Player m = Bukkit.getPlayer(mate.id);
                    if (mate.side == d.side && g.active(m, mate) && Game.near(m.getLocation(), at, 6)) heal(d, m, 8, !m.equals(p));
                }
            }
            case BERSERKER -> {
                p.setVelocity(look.multiply(1.2).setY(0.7));
                p.setFallDistance(-10);
                p.getWorld().playSound(at, Sound.ENTITY_RAVAGER_ROAR, 0.7f, 1.3f);
            }
            case ENGINEER -> {
                Vector f = look.setY(0).normalize();
                Location base = at.clone().add(f.clone().multiply(2));
                Vector right = new Vector(-f.getZ(), 0, f.getX());
                for (int i = -1; i <= 1; i++) {
                    Block b = base.clone().add(right.clone().multiply(i)).getBlock();
                    g.barricade(b, Material.OAK_FENCE, 10);
                    g.barricade(b.getRelative(BlockFace.UP), Material.OAK_FENCE, 10);
                }
            }
        }
        return true;
    }

    private static boolean secondary(KingdomClash plugin, Player p, PData d) {
        Game g = plugin.game;
        Location at = p.getLocation();
        switch (d.kit) {
            case KNIGHT -> {
                for (PData mate : g.players.values()) {
                    Player m = Bukkit.getPlayer(mate.id);
                    if (mate.side == d.side && g.active(m, mate) && Game.near(m.getLocation(), at, 8))
                        Game.effect(m, PotionEffectType.RESISTANCE, 80, 0);
                }
                p.getWorld().playSound(at, Sound.EVENT_RAID_HORN, 1, 1);
            }
            case ARCHER -> {
                p.setVelocity(at.getDirection().setY(0).normalize().multiply(-1.2).setY(0.5));
                p.setFallDistance(-6);
            }
            case ASSASSIN -> {
                p.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at.clone().add(0, 1, 0), 60, 2, 1, 2, 0.01);
                g.enemies(d.side, at, 5).forEach(t -> Game.effect(t, PotionEffectType.BLINDNESS, 60, 0));
                Game.effect(p, PotionEffectType.SPEED, 60, 1);
            }
            case MAGE -> {
                List<LivingEntity> targets = g.enemies(d.side, at, 5);
                if (targets.isEmpty()) return false;
                p.getWorld().spawnParticle(Particle.SNOWFLAKE, at.clone().add(0, 1, 0), 150, 3, 0.5, 3, 0.02);
                targets.forEach(t -> {
                    g.skillDamage(t, 4, p);
                    Game.effect(t, PotionEffectType.SLOWNESS, 80, 2);
                });
            }
            case HEALER -> {
                Player weakest = null;
                for (PData mate : g.players.values()) {
                    Player m = Bukkit.getPlayer(mate.id);
                    if (mate.side == d.side && g.active(m, mate) && Game.near(m.getLocation(), at, 12)
                            && (weakest == null || m.getHealth() < weakest.getHealth())) weakest = m;
                }
                if (weakest == null) return false;
                Game.effect(weakest, PotionEffectType.ABSORPTION, 160, 1);
            }
            case BERSERKER -> {
                List<LivingEntity> targets = g.enemies(d.side, at, 6);
                if (targets.isEmpty()) return false;
                targets.forEach(t -> Game.effect(t, PotionEffectType.WEAKNESS, 100, 0));
                p.getWorld().playSound(at, Sound.ENTITY_RAVAGER_ROAR, 1, 0.8f);
            }
            case ENGINEER -> {
                Block target = p.getTargetBlockExact(8);
                if (target == null) return false;
                Block above = target.getRelative(BlockFace.UP);
                for (int x = -1; x <= 1; x++)
                    for (int z = -1; z <= 1; z++) g.barricade(above.getRelative(x, 0, z), Material.COBWEB, 8);
            }
        }
        return true;
    }

    static void ultimate(KingdomClash plugin, Player p, PData d) {
        Game g = plugin.game;
        if (d.ult < 100) {
            p.sendActionBar(KingdomClash.c("&cUltimate " + (int) d.ult + "%"));
            return;
        }
        Location at = p.getLocation();
        switch (d.kit) {
            case KNIGHT -> g.dome(d.side, at);
            case ARCHER -> {
                Location target = aim(p);
                for (int i = 0; i < 25; i++) {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (!g.running) return;
                        Location from = target.clone().add(RANDOM.nextDouble() * 12 - 6, 15, RANDOM.nextDouble() * 12 - 6);
                        Arrow a = from.getWorld().spawnArrow(from, new Vector(0, -1, 0), 1.6f, 1);
                        a.setShooter(p);
                        a.setFireTicks(100);
                        a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                        g.tags.put(a.getUniqueId(), new Game.Tag(d.side, "rain", d.id, System.currentTimeMillis() + 5000));
                    }, i * 2L);
                }
            }
            case ASSASSIN -> {
                d.strikeReady = true;
                d.strikeUntil = System.currentTimeMillis() + 5000;
                Game.effect(p, PotionEffectType.INVISIBILITY, 100, 0);
                Game.effect(p, PotionEffectType.SPEED, 100, 2);
                // hidePlayer also hides armour from enemies
                for (PData other : g.players.values()) {
                    Player enemy = Bukkit.getPlayer(other.id);
                    if (other.side != d.side && enemy != null) enemy.hidePlayer(plugin, p);
                }
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (System.currentTimeMillis() < d.strikeUntil - 200) return;
                    d.strikeReady = false;
                    for (Player other : Bukkit.getOnlinePlayers()) other.showPlayer(plugin, p);
                }, 100L);
            }
            case MAGE -> {
                Location target = aim(p);
                for (int i = 0; i < 20; i++) {
                    Location l = target.clone().add(0, 20 - i, 0);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> l.getWorld().spawnParticle(Particle.FLAME, l, 40, 0.8, 0.8, 0.8, 0.02), i);
                }
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!g.running || !p.isOnline()) return;
                    target.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, target, 4, 2, 0, 2, 0);
                    target.getWorld().playSound(target, Sound.ENTITY_GENERIC_EXPLODE, 2, 0.7f);
                    g.enemies(d.side, target, 6).forEach(t -> {
                        g.skillDamage(t, 12, p);
                        if (g.players.containsKey(t.getUniqueId())) t.setVelocity(new Vector(0, 0.9, 0));
                    });
                }, 20L);
            }
            case HEALER -> {
                for (PData mate : g.players.values()) {
                    Player m = Bukkit.getPlayer(mate.id);
                    if (mate.side != d.side || !g.active(m, mate) || !Game.near(m.getLocation(), at, 10)) continue;
                    heal(d, m, 100, !m.equals(p));
                    for (PotionEffectType bad : new PotionEffectType[]{PotionEffectType.SLOWNESS, PotionEffectType.BLINDNESS,
                            PotionEffectType.WEAKNESS, PotionEffectType.POISON, PotionEffectType.WITHER, PotionEffectType.DARKNESS}) {
                        m.removePotionEffect(bad);
                    }
                    m.setFireTicks(0);
                    Game.effect(m, PotionEffectType.ABSORPTION, 160, 1);
                }
            }
            case BERSERKER -> {
                d.rageUntil = System.currentTimeMillis() + 7000;
                Game.effect(p, PotionEffectType.STRENGTH, 140, 1);
                Game.effect(p, PotionEffectType.SPEED, 140, 1);
            }
            case ENGINEER -> {
                Snowman golem = (Snowman) p.getWorld().spawnEntity(at, EntityType.SNOW_GOLEM);
                golem.setAI(false);
                golem.setPersistent(false);
                golem.getAttribute(Attribute.GENERIC_MAX_HEALTH).setBaseValue(40);
                golem.setHealth(40);
                golem.setCustomName(KingdomClash.c(d.side.color + "Menara Meriam"));
                golem.setCustomNameVisible(true);
                g.tags.put(golem.getUniqueId(), new Game.Tag(d.side, "turret", d.id, System.currentTimeMillis() + 15000));
            }
        }
        d.ult = 0;
        g.broadcast(d.side.color + p.getName() + " &7mengaktifkan &e" + d.kit.ultimate + "!");
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.5f, 1.3f);
    }

    private static Location aim(Player p) {
        Block b = p.getTargetBlockExact(40);
        return b != null ? b.getLocation().add(0.5, 1, 0.5)
                : p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(15));
    }

    private static void heal(PData healer, Player target, double amount, boolean credit) {
        double before = target.getHealth();
        double after = Math.min(target.getAttribute(Attribute.GENERIC_MAX_HEALTH).getValue(), before + amount);
        target.setHealth(after);
        target.getWorld().spawnParticle(Particle.HEART, target.getLocation().add(0, 2, 0), 4, 0.3, 0.3, 0.3, 0);
        if (credit) {
            healer.healing += after - before;
            healer.charge(after - before);
        }
    }
}
