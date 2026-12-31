package com.kingdomclash;

import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class KingdomClash extends JavaPlugin {
    Game game;
    Arena arena;
    Gui gui;
    private final Map<UUID, Long> confirm = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        arena = new Arena(this);
        game = new Game(this);
        gui = new Gui(this);
        getServer().getPluginManager().registerEvents(game, this);
        getServer().getPluginManager().registerEvents(gui, this);
        getServer().getScheduler().runTaskTimer(this, game::fastTick, 5L, 5L);
        getServer().getScheduler().runTaskTimer(this, game::secondTick, 20L, 20L);
        getServer().getOnlinePlayers().forEach(game::restore);
    }

    @Override
    public void onDisable() {
        if (game != null) game.shutdown();
        if (arena != null) arena.shutdown();
    }

    static String c(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    void msg(CommandSender to, String s) {
        to.sendMessage(c("&6[KingdomClash] &f" + s));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            msg(sender, "Arahan ini untuk pemain sahaja.");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "join" -> game.join(p, args.length > 1 ? Side.parse(args[1]) : null);
            case "leave" -> game.leave(p);
            case "kit" -> {
                PData d = game.players.get(p.getUniqueId());
                if (d == null) msg(p, "Sertai dahulu: /kc join");
                else if (game.running) msg(p, "Tukar kit di Altar pangkalan anda.");
                else gui.openKits(p, false);
            }
            case "admin", "start", "stop", "setlobby", "buildmap", "undomap", "reload" -> {
                if (!p.hasPermission("kingdomclash.admin")) msg(p, "&cTiada kebenaran.");
                else {
                    if (sub.equals("buildmap") && args.length > 1) {
                        getConfig().set("map-theme", args[1].equalsIgnoreCase("end") ? "END" : "OVERWORLD");
                        saveConfig();
                    }
                    admin(p, sub);
                }
            }
            default -> msg(p, "/kc <join|leave|kit|admin|start|stop|setlobby|buildmap|undomap|reload>");
        }
        return true;
    }

    void admin(Player p, String action) {
        switch (action) {
            case "admin" -> gui.openAdmin(p);
            case "start" -> game.start(p);
            case "stop" -> game.end(null, "Ditamatkan oleh admin");
            case "setlobby" -> {
                getConfig().set("lobby", p.getLocation());
                saveConfig();
                msg(p, "&aLobi utama ditetapkan.");
            }
            case "buildmap" -> {
                if (game.running) { msg(p, "&cTamatkan perlawanan dahulu."); return; }
                Long t = confirm.get(p.getUniqueId());
                if (t == null || System.currentTimeMillis() - t > 15000) {
                    confirm.put(p.getUniqueId(), System.currentTimeMillis());
                    msg(p, "&eIni akan menulis ganti kawasan 251x250 di sekeliling anda. Ulang dalam 15s untuk sahkan.");
                    return;
                }
                confirm.remove(p.getUniqueId());
                arena.build(p);
            }
            case "undomap" -> {
                if (game.running) msg(p, "&cTamatkan perlawanan dahulu.");
                else arena.undo(p);
            }
            case "reload" -> {
                if (game.running) msg(p, "&cTamatkan perlawanan dahulu.");
                else { reloadConfig(); game.loadSettings(); msg(p, "Config dimuat semula."); }
            }
            default -> { }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] args) {
        if (args.length == 1) {
            return List.of("join", "leave", "kit", "admin", "start", "stop", "setlobby", "buildmap", "undomap", "reload")
                    .stream().filter(x -> x.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("join")) return List.of("red", "blue");
        if (args.length == 2 && args[0].equalsIgnoreCase("buildmap")) return List.of("end", "overworld");
        return List.of();
    }
}
