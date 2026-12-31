package com.kingdomclash;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public class Arena {
    static final int SIZE = 251, LOW = -9, HIGH = 36, MID = 125;
    private static final int[] LANES = {45, 125, 205};
    private static final long BUDGET_NANOS = 25_000_000L;

    private final KingdomClash plugin;
    private final Map<Long, Material> overlay = new HashMap<>();
    private BukkitTask task;
    private Closeable stream;
    private boolean loading;
    private boolean end; // blue half themed as The End

    Arena(KingdomClash plugin) {
        this.plugin = plugin;
    }

    private File journal() {
        return new File(plugin.getDataFolder(), "undo.dat.gz");
    }

    boolean busy() {
        return loading || task != null;
    }

    void shutdown() {
        if (task != null) task.cancel();
        task = null;
        close();
    }

    private void close() {
        try {
            if (stream != null) stream.close();
        } catch (IOException e) {
            plugin.getLogger().warning("Closing journal: " + e.getMessage());
        }
        stream = null;
    }

    private void finish(World w) {
        if (task != null) task.cancel();
        task = null;
        close();
        w.removePluginChunkTickets(plugin);
    }

    private void loadChunks(World w, int ox, int oz, Runnable then) {
        loading = true;
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (int cx = ox >> 4; cx <= (ox + SIZE - 1) >> 4; cx++)
            for (int cz = oz >> 4; cz <= (oz + SIZE - 1) >> 4; cz++)
                futures.add(w.getChunkAtAsync(cx, cz).thenAccept(c -> c.addPluginChunkTicket(plugin)));
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).whenComplete((v, error) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    loading = false;
                    if (error != null) {
                        plugin.getLogger().severe("Chunk loading failed: " + error);
                        w.removePluginChunkTickets(plugin);
                    } else then.run();
                }));
    }

    // ---------------- build ----------------

    void build(Player admin) {
        if (busy()) { plugin.msg(admin, "&cSedang sibuk."); return; }
        if (journal().exists()) { plugin.msg(admin, "&cPeta lama wujud. Guna /kc undomap dahulu."); return; }
        World w = admin.getWorld();
        int ox = admin.getLocation().getBlockX() - MID, oz = admin.getLocation().getBlockZ() - MID;
        int oy = Math.max(w.getMinHeight() - LOW, Math.min(w.getMaxHeight() - HIGH - 1, admin.getLocation().getBlockY() - 1));
        plugin.getConfig().set("arena", null);
        plugin.saveConfig();
        end = "END".equalsIgnoreCase(plugin.getConfig().getString("map-theme"));
        design();
        plugin.msg(admin, "&eMemuatkan chunk...");
        loadChunks(w, ox, oz, () -> place(admin, w, ox, oy, oz));
    }

    private void place(Player admin, World w, int ox, int oy, int oz) {
        DataOutputStream out;
        try {
            plugin.getDataFolder().mkdirs();
            out = new DataOutputStream(new GZIPOutputStream(new FileOutputStream(journal()), true));
            out.writeUTF(w.getName());
            out.writeInt(ox);
            out.writeInt(oz);
            stream = out;
        } catch (IOException e) {
            plugin.msg(admin, "&cGagal mencipta fail undo: " + e.getMessage());
            w.removePluginChunkTickets(plugin);
            return;
        }
        Map<String, Integer> palette = new HashMap<>();
        Map<Material, BlockData> cache = new EnumMap<>(Material.class);
        int[] column = {0}, shown = {0};
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long start = System.nanoTime();
            try {
                while (column[0] < SIZE * SIZE && System.nanoTime() - start < BUDGET_NANOS) {
                    int x = column[0] / SIZE, z = column[0] % SIZE;
                    for (int y = LOW; y <= HIGH; y++) {
                        Material m = overlay.getOrDefault(key(x, y, z), terrain(x, y, z));
                        BlockData data = cache.computeIfAbsent(m, k -> {
                            BlockData d = k.createBlockData();
                            if (d instanceof Leaves leaves) leaves.setPersistent(true);
                            return d;
                        });
                        Block b = w.getBlockAt(ox + x, oy + y, oz + z);
                        BlockData old = b.getBlockData();
                        if (old.equals(data)) continue;
                        // journal first, then change
                        String s = old.getAsString();
                        Integer id = palette.get(s);
                        out.writeInt(b.getX());
                        out.writeShort(b.getY());
                        out.writeInt(b.getZ());
                        out.writeShort(id == null ? palette.size() : id);
                        if (id == null) {
                            palette.put(s, palette.size());
                            out.writeUTF(s);
                        }
                        b.setBlockData(data, false);
                    }
                    column[0]++;
                }
                out.flush();
            } catch (IOException e) {
                plugin.msg(admin, "&cBina dihentikan: " + e.getMessage());
                finish(w);
                return;
            }
            int percent = column[0] * 100 / (SIZE * SIZE);
            if (percent >= shown[0] + 10) {
                shown[0] = percent / 10 * 10;
                plugin.msg(admin, "&eMembina... " + shown[0] + "%");
            }
            if (column[0] >= SIZE * SIZE) {
                finish(w);
                overlay.clear();
                saveArena(w, ox, oy, oz);
                plugin.msg(admin, "&aPeta siap! Konfigurasi disimpan.");
            }
        }, 1L, 1L);
    }

    private void saveArena(World w, int ox, int oy, int oz) {
        var c = plugin.getConfig();
        c.set("arena.min", new Location(w, ox, oy + LOW, oz));
        c.set("arena.max", new Location(w, ox + SIZE - 1, oy + HIGH, oz + SIZE - 1));
        for (Side s : Side.values()) {
            String k = s.name().toLowerCase(Locale.ROOT);
            int dir = s == Side.BLUE ? 1 : -1, cx = s == Side.BLUE ? 25 : 225;
            c.set("arena.spawn." + k, spot(w, ox, oy, oz, cx - dir * 13, 1, MID, -90f * dir));
            c.set("arena.core." + k, spot(w, ox, oy, oz, cx - dir * 6, 1, MID, 0));
            c.set("arena.fountain." + k, spot(w, ox, oy, oz, cx, 1, MID + 12, 0));
            c.set("arena.altar." + k, spot(w, ox, oy, oz, cx, 1, MID - 12, 0));
            int gx = cx + dir * 20;
            c.set("arena.gate." + k + ".min", new Location(w, ox + Math.min(gx, gx - dir), oy + 1, oz + MID - 2));
            c.set("arena.gate." + k + ".max", new Location(w, ox + Math.max(gx, gx - dir), oy + 5, oz + MID + 2));
            c.set("arena.gatecentre." + k, spot(w, ox, oy, oz, gx, 3, MID, 0));
        }
        for (int i = 0; i < 3; i++) c.set("arena.point." + i, spot(w, ox, oy, oz, MID, 1, LANES[i], 0));
        c.set("arena.boss", spot(w, ox, oy, oz, MID, 1, MID + 7, 0));
        int[][] zones = {{90, 45}, {160, 45}, {125, 112}, {90, 125}, {160, 125}, {90, 205}, {160, 205}};
        c.set("arena.supply", Arrays.stream(zones).map(z -> new Location(w, ox + z[0], oy + 1, oz + z[1])).toList());
        c.set("arena.built", true);
        plugin.saveConfig();
    }

    private static Location spot(World w, int ox, int oy, int oz, int x, int y, int z, float yaw) {
        return new Location(w, ox + x + 0.5, oy + y, oz + z + 0.5, yaw, 0);
    }

    // ---------------- undo ----------------

    void undo(Player admin) {
        if (busy()) { plugin.msg(admin, "&cSedang sibuk."); return; }
        if (!journal().exists()) { plugin.msg(admin, "&cTiada peta untuk dipadam."); return; }
        DataInputStream in;
        World w;
        int ox, oz;
        try {
            in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(journal()))));
            stream = in;
            w = Bukkit.getWorld(in.readUTF());
            ox = in.readInt();
            oz = in.readInt();
        } catch (IOException e) {
            plugin.msg(admin, "&cFail undo rosak: " + e.getMessage());
            close();
            return;
        }
        if (w == null) { plugin.msg(admin, "&cDunia peta tidak dimuatkan."); close(); return; }
        plugin.getConfig().set("arena", null);
        plugin.saveConfig();
        plugin.msg(admin, "&eMemulihkan kawasan...");
        World world = w;
        List<BlockData> palette = new ArrayList<>();
        loadChunks(world, ox, oz, () -> task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long start = System.nanoTime();
            try {
                while (System.nanoTime() - start < BUDGET_NANOS) {
                    int x = in.readInt(), y = in.readShort(), z = in.readInt(), id = in.readShort();
                    if (id == palette.size()) palette.add(Bukkit.createBlockData(in.readUTF()));
                    world.getBlockAt(x, y, z).setBlockData(palette.get(id), false);
                }
            } catch (EOFException end) {
                finish(world);
                if (!journal().delete()) plugin.getLogger().warning("Delete undo.dat.gz manually.");
                plugin.msg(admin, "&aPeta dipadam, kawasan dipulihkan.");
            } catch (IOException e) {
                finish(world);
                plugin.msg(admin, "&cUndo gagal: " + e.getMessage());
            }
        }, 1L, 1L));
    }

    // ---------------- runtime map changes ----------------

    void mark(int point, Side owner) {
        Location l = plugin.game.loc("point." + point);
        if (l == null) return;
        Material m = owner == null ? Material.WHITE_CONCRETE : owner == Side.RED ? Material.RED_CONCRETE : Material.BLUE_CONCRETE;
        for (int x = -1; x <= 1; x++)
            for (int z = -1; z <= 1; z++) l.getBlock().getRelative(x, -1, z).setType(m, false);
    }

    void gate(Side s, boolean closed) {
        String k = "gate." + s.name().toLowerCase(Locale.ROOT);
        Location a = plugin.game.loc(k + ".min"), b = plugin.game.loc(k + ".max");
        if (a == null || b == null) return;
        for (int x = a.getBlockX(); x <= b.getBlockX(); x++)
            for (int y = a.getBlockY(); y <= b.getBlockY(); y++)
                for (int z = a.getBlockZ(); z <= b.getBlockZ(); z++)
                    a.getWorld().getBlockAt(x, y, z).setType(closed ? Material.DARK_OAK_PLANKS : Material.AIR, false);
    }

    // ---------------- design ----------------

    private static long key(int x, int y, int z) {
        return ((long) x << 24) | ((long) z << 8) | (y - LOW);
    }

    private void put(int x, int y, int z, Material m) {
        if (x >= 0 && x < SIZE && z >= 0 && z < SIZE && y >= LOW && y <= HIGH) overlay.put(key(x, y, z), m);
    }

    private static int laneDistance(int z) {
        int best = SIZE;
        for (int lane : LANES) best = Math.min(best, Math.abs(z - lane));
        return best;
    }

    private static int river(int z) {
        return 72 + (int) Math.round(6 * Math.sin(z / 18.0));
    }

    private static int hash(int x, int z) {
        return Math.floorMod((x * 73856093) ^ (z * 19349663), 1000);
    }

    private Material terrain(int x, int y, int z) {
        boolean edge = z == 0 || z == SIZE - 1;
        if (x >= 121 && x <= 129) { // the Great Rift
            if (y == LOW) return Material.OBSIDIAN;
            if (y > 0) return Material.AIR;
            if (edge) return Material.OBSIDIAN;
            return y == LOW + 1 ? Material.LAVA : Material.AIR;
        }
        boolean blue = x < MID;
        // grass and crimson bleed into each other near the rift
        boolean grass = blue ? !(x > 107 && hash(x, z) < (x - 107) * 65) : x < 143 && hash(x, z) < (143 - x) * 65;
        int lane = laneDistance(z), rx = blue ? river(z) : 250 - river(z);
        boolean path = lane <= 2 && x > 49 && x < 201;
        if (end && blue) return endTerrain(x, y, z, grass, path, lane);
        boolean water = blue && Math.abs(x - rx) <= 2 && !edge;
        boolean fissure = !blue && Math.abs(x - rx) <= 1;
        if (y > 1) return Material.AIR;
        if (y == 1) {
            if (path || water || fissure || hash(z, x) > 90) return Material.AIR;
            if (!grass) return end && x > 129 && x < 143 && hash(x, z) < (143 - x) * 65 ? Material.AIR : Material.CRIMSON_ROOTS;
            return hash(z, x) < 12 ? Material.POPPY : hash(z, x) < 24 ? Material.CORNFLOWER : Material.SHORT_GRASS;
        }
        if (water && y >= -1) return y == 0 && lane <= 3 ? Material.OAK_PLANKS : Material.WATER;
        if (water && y == -2) return Material.SAND;
        if (y == 0) {
            if (fissure && lane > 3) return Material.MAGMA_BLOCK;
            if (path) return blue ? Material.GRAVEL : Material.BLACKSTONE;
            if (grass) return end ? Material.END_STONE : Material.GRASS_BLOCK;
            return Math.sin(x / 9.0) + Math.cos(z / 11.0) > 0.6 ? Material.WARPED_NYLIUM : Material.CRIMSON_NYLIUM;
        }
        if (!blue) return Material.NETHERRACK;
        return y >= -3 ? Material.DIRT : Material.STONE;
    }

    /** End half: end stone ground, purpur roads and a flat glass "void stream". */
    private Material endTerrain(int x, int y, int z, boolean clean, boolean path, int lane) {
        boolean stream = Math.abs(x - river(z)) <= 2;
        if (y > 1) return Material.AIR;
        if (y == 1) return clean && !path && !stream && hash(z, x) < 6 ? Material.END_ROD : Material.AIR;
        if (stream && y == 0) return lane <= 3 ? Material.PURPUR_BLOCK : Material.PURPLE_STAINED_GLASS;
        if (stream && y == -1) return Material.BLACK_CONCRETE;
        if (y < 0) return Material.END_STONE;
        if (!clean) return Material.CRIMSON_NYLIUM;
        if (path) return Material.END_STONE_BRICKS;
        return hash(x, z) < 40 ? Material.OBSIDIAN : Material.END_STONE;
    }

    private void design() {
        overlay.clear();
        // bridges
        for (int lane : new int[]{45, 205}) {
            for (int x = 119; x <= 131; x++) {
                for (int w = -3; w <= 3; w++) {
                    put(x, 0, lane + w, x >= MID ? Material.RED_NETHER_BRICKS : end ? Material.PURPUR_BLOCK : Material.STONE_BRICKS);
                    if (Math.abs(w) == 3 && x >= 121 && x <= 129)
                        put(x, 1, lane + w, x >= MID ? Material.RED_NETHER_BRICK_WALL : end ? Material.END_STONE_BRICK_WALL : Material.STONE_BRICK_WALL);
                }
            }
        }
        // central bridge and boss pit
        for (int x = 115; x <= 135; x++)
            for (int z = 115; z <= 135; z++) {
                put(x, 0, z, hash(x, z) < 300 ? Material.CRYING_OBSIDIAN : Material.POLISHED_BLACKSTONE_BRICKS);
                put(x, 1, z, Material.AIR);
            }
        fortress(25, 1, end ? Material.END_STONE_BRICKS : Material.STONE_BRICKS, end ? Material.PURPUR_BLOCK : Material.QUARTZ_BRICKS,
                end ? Material.PURPLE_STAINED_GLASS : Material.WATER, Material.BLUE_STAINED_GLASS, Material.BLUE_WOOL);
        fortress(225, -1, Material.RED_NETHER_BRICKS, Material.OBSIDIAN, Material.LAVA, Material.RED_STAINED_GLASS, Material.RED_WOOL);
        forests();
    }

    private void fortress(int cx, int dir, Material wall, Material trim, Material moat, Material glass, Material banner) {
        for (int dx = -24; dx <= 24; dx++) {
            for (int dz = -24; dz <= 24; dz++) {
                int d = Math.max(Math.abs(dx), Math.abs(dz)), x = cx + dx, z = MID + dz;
                boolean gateway = dx * dir >= 19 && Math.abs(dz) <= 2;
                if (d <= 21) {
                    put(x, 0, z, d < 19 ? Material.POLISHED_ANDESITE : wall);
                    put(x, 1, z, Material.AIR);
                } else if (gateway) {
                    put(x, 0, z, Material.SPRUCE_PLANKS); // drawbridge
                    put(x, 1, z, Material.AIR);
                } else {
                    put(x, 0, z, moat);
                    put(x, -1, z, moat);
                    put(x, -2, z, Material.OBSIDIAN);
                    put(x, 1, z, Material.AIR);
                }
                if (d == 19 || d == 20) {
                    for (int y = 1; y <= 8; y++)
                        if (!gateway || y > 5) put(x, y, z, y == 8 || y == 6 ? trim : wall);
                    if (d == 20 && Math.floorMod(dx + dz, 2) == 0) put(x, 9, z, trim);
                }
            }
        }
        for (int sx = -20; sx <= 20; sx += 40) {
            for (int sz = -20; sz <= 20; sz += 40) {
                for (int dx = -3; dx <= 3; dx++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        double r = Math.sqrt(dx * dx + dz * dz);
                        if (r > 3.3) continue;
                        for (int y = 0; y <= 14; y++) put(cx + sx + dx, y, MID + sz + dz, y == 14 ? trim : wall);
                        for (int y = 15; y <= 21 - (int) (r * 2); y++) put(cx + sx + dx, y, MID + sz + dz, banner);
                    }
                }
            }
        }
        int core = cx - dir * 6;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                put(core + dx, 0, MID + dz, Material.IRON_BLOCK);
                put(cx + dx, 0, MID + 12 + dz, Material.PRISMARINE);
            }
        put(core, 1, MID, Material.BEACON);
        put(core, 2, MID, glass);
        put(cx, 0, MID + 12, Material.SEA_LANTERN);
        put(cx, 1, MID - 12, Material.LODESTONE);
    }

    private void forests() {
        Random r = new Random(42);
        for (int n = 0; n < 260; n++) {
            int x = 52 + r.nextInt(60), z = 4 + r.nextInt(SIZE - 8), height = 4 + r.nextInt(3);
            if (laneDistance(z) < 8 || Math.abs(x - river(z)) < 5) continue;
            boolean cherry = r.nextInt(4) == 0;
            if (!end) tree(x, z, height, cherry ? Material.CHERRY_LOG : Material.OAK_LOG, cherry ? Material.CHERRY_LEAVES : Material.OAK_LEAVES);
            else if (cherry) { // obsidian spike
                for (int y = 1; y <= height * 2; y++) put(x, y, z, Material.OBSIDIAN);
                put(x, height * 2 + 1, z, Material.END_ROD);
            } else tree(x, z, height, Material.PURPUR_PILLAR, Material.PURPLE_WOOL); // chorus-style tree
            int mx = 250 - x; // mirrored cover keeps both halves fair
            if (r.nextBoolean()) {
                for (int y = 1; y <= height * 2; y++) put(mx, y, z, Material.BASALT);
                for (int y = 1; y <= height; y++) put(mx + 1, y, z, Material.BASALT);
            } else {
                boolean warped = r.nextBoolean();
                tree(mx, z, height, warped ? Material.WARPED_STEM : Material.CRIMSON_STEM,
                        warped ? Material.WARPED_WART_BLOCK : Material.NETHER_WART_BLOCK);
            }
        }
    }

    private void tree(int x, int z, int height, Material log, Material leaf) {
        for (int dx = -2; dx <= 2; dx++)
            for (int dy = -1; dy <= 2; dy++)
                for (int dz = -2; dz <= 2; dz++)
                    if (dx * dx + dy * dy + dz * dz <= 6) put(x + dx, height + dy, z + dz, leaf);
        for (int y = 1; y <= height; y++) put(x, y, z, log);
    }
}
