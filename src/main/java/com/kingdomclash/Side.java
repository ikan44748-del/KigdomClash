package com.kingdomclash;

public enum Side {
    RED("&c", "Empayar Merah"), BLUE("&9", "Empayar Biru");

    final String color, title;

    Side(String color, String title) {
        this.color = color;
        this.title = title;
    }

    Side other() {
        return this == RED ? BLUE : RED;
    }

    static Side parse(String s) {
        if (s.equalsIgnoreCase("red") || s.equalsIgnoreCase("merah")) return RED;
        if (s.equalsIgnoreCase("blue") || s.equalsIgnoreCase("biru")) return BLUE;
        return null;
    }
}
