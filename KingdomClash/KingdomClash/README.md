# KingdomClash (Paper 1.21.1, Java 21)

Build: `mvn clean package`, then copy `target/KingdomClash-1.0.0.jar` to `plugins/`.

## Setup (test server first)
1. Stand in open space and run `/kc buildmap` twice. It overwrites 251x251 around you (about 3 million blocks checked, allow a few minutes).
2. Run `/kc setlobby`, then `/kc admin`.
3. Players: `/kc join [red|blue]`, `/kc kit`. Admin: start the match from the panel.

For solo testing turn on Test Mode, start, then use Dummy, Instant Kit and Full Ultimate.

Map themes: `/kc buildmap end` (End vs Nether) or `/kc buildmap overworld`. The choice is saved and used by the admin panel button.

## Controls
Right-click the kit item (Archer: dagger, Engineer: wrench) = primary. Sneak + right-click = secondary. Q or F = ultimate.
Left-click the enemy beacon to damage the Core. Right-click the lodestone to upgrade. Right-click the supply chest to claim it.

## Design choices where the brief was silent
- Secondary skills: Laungan Perang, Lompatan Undur, Asap Kabur, Nova Fros, Perisai Suci, Raungan, Jerat Sawang.
- Classic, Domination and Siege end after `match-minutes` (most points; Siege: most Core HP).
- Siege: holding the central point fires a TNT cannon (visual effect) every 10s; 6 hits break the gate.
- A destroyed Core outside Siege gives +200 points.

## Limits
- Undo restores blocks only, not chest contents, sign text or entities.
- One arena and one match at a time.
- Player inventories are backed up in `plugins/KingdomClash/snapshots/` and restored after the match or on rejoin.
