package com.ll.data;

import static java.lang.Math.*;
import java.util.*;

// Teammate drains (field report 2026-11-25: "i cant seem to find def
// reduction ... it might not be clear for raids where i dont have ralos
// but my team mate does"): defence reductions the rest of the team has
// already landed, so the whole search - the sets, your own spec, the
// kill time - runs against the lowered target.
// <p>A port of the official calculator's DefenceReduction.ts: its order
// (sceptre or vulnerability, maul, warhammer, arclight, emberlight,
// ralos, godsword), its truncation and the per-boss floors. The spec is
// "dwh:2,bgs:40,vulnerability:1" in the calculator's OWN keys, so the
// wiki link carries it as it is. Seercull and the eye of ayak are left
// out.
public class TeamDrains {
// The spec as key -> count (hits, godsword damage, or 1 for a switch); zeroes and junk dropped.
public static Map<String, Integer> parse(String spec) {
    Map<String, Integer> out = new TreeMap<>();
    if (spec != null) {
        for (String part : spec.split(",")) {
            if (part.matches("[A-Za-z]+:[1-9][0-9]{0,3}")) out.put(part.split(":")[0], Integer.parseInt(part.split(":")[1]));
        }
    }
    return out;
}

// The spec with one drain set to n, in its one spelling: keys in order,
// zeroes and junk gone - what the page param holds and the Team row sends.
public static String with(String spec, String key, int n) {
    Map<String, Integer> next = parse(spec);
    next.put(key, n);
    var out = new StringJoiner(",");
    next.forEach((k, v) -> {
        if (v > 0) out.add(k + ":" + v);
    });
    return out.toString();
}

// The monster with the spec's drains on it; itself when there is nothing
// to apply or it is already drained (apply to the undrained row only).
public static Monster apply(Monster mob, String spec) {
    Map<String, Integer> n = parse(spec);
    if (mob == null || n.isEmpty() || !mob.team.isEmpty()) return mob;
    int floor = DefenceFloors.floorFor(mob), base = mob.defence, def = base, magic = mob.magic;
    if (n.containsKey("accursed")) {
        def = def * 17 / 20;
        magic = magic * 17 / 20;
    } else if (n.containsKey("vulnerability")) def = def * 9 / 10;
    def = max(floor, def);
    for (int i = n.getOrDefault("elderMaul", 0); i > 0; i--) def = max(floor, def - def * 35 / 100);
    for (int i = n.getOrDefault("dwh", 0); i > 0; i--) def = max(floor, def - def * 3 / 10);
    // Arclight and emberlight measure off the BASE level, more on a demon.
    int demon = mob.hasAttribute("demon") ? 1 : 0;
    def = max(floor, def - n.getOrDefault("arclight", 0) * ((1 + demon) * base / 20 + 1));
    def = max(floor, def - n.getOrDefault("emberlight", 0) * ((1 + 2 * demon) * base / 20 + 1));
    for (int i = n.getOrDefault("tonalztic", 0); i > 0; i--) def = max(floor, def - magic / 8);
    // Godsword damage past a Defence of 0 spills into Strength, Attack, then
    // Magic; a skill left above 0 (a floor too) stops it.
    int dmg = n.getOrDefault("bgs", 0), start = def;
    def = max(floor, def - dmg);
    dmg = def > 0 ? 0 : dmg - start;
    for (int level : new int[]{mob.offence.strengthLevel, mob.offence.attackLevel}) dmg = level > dmg ? 0 : dmg - level;
    magic = max(0, magic - dmg);
    Monster out = mob.withDefence(def);
    out.magic = magic;
    out.team = spec;
    return out;
}
}
