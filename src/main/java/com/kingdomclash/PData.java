package com.kingdomclash;

import java.util.*;

public class PData {
    final UUID id;
    Side side;
    Kit kit = Kit.KNIGHT;
    int weaponTier = 1, armorTier = 1, shards;
    boolean ultRate, respawning, strikeReady;
    double ult;
    long cdPrimary, cdSecondary, lastSwap, lastCoreHit, rageUntil, strikeUntil;
    int streak, kills, assists, deaths, captureSeconds;
    double objectiveDamage, healing;
    final Map<UUID, Long> attackers = new HashMap<>();

    PData(UUID id, Side side) {
        this.id = id;
        this.side = side;
    }

    void charge(double amount) {
        ult = Math.min(100, ult + amount * (ultRate ? 1.2 : 1.0));
    }

    void resetMatch() {
        weaponTier = armorTier = 1;
        shards = streak = kills = assists = deaths = captureSeconds = 0;
        ult = objectiveDamage = healing = 0;
        cdPrimary = cdSecondary = lastSwap = rageUntil = strikeUntil = 0;
        ultRate = respawning = strikeReady = false;
        attackers.clear();
    }

    double score() {
        return kills * 10 + assists * 5 + captureSeconds + objectiveDamage * 0.2 + healing * 0.5;
    }
}
