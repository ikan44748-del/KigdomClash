package com.kingdomclash;

public enum Mode {
    CLASSIC("Perang Klasik"), DOMINATION("Dominasi Wilayah"),
    SIEGE("Pengepungan Kubu"), BOSSHUNT("Pemburuan Raja Raksasa");

    final String title;

    Mode(String title) {
        this.title = title;
    }
}
