// Derived from guccifurs/best-dps (BSD-2-Clause, Copyright (c) 2026, Noid) - see licenses/best-dps-LICENSE.
package com.ll.data;

import lombok.*;

@AllArgsConstructor
@Getter
public class Stats {
public static Stats ZERO = new Stats(0, 0, 0, 0, 0, 0, 0, 0, 0);

public int stab;
public int slash;
public int crush;
public int magic;
public int ranged;
public int strength;
public int rangedStrength;
public int magicDamage;
public int prayer;

// Every stat of the block equal.
public boolean same(Stats b) {
    return stab == b.stab && slash == b.slash && crush == b.crush && magic == b.magic && ranged == b.ranged
        && strength == b.strength && rangedStrength == b.rangedStrength && magicDamage == b.magicDamage && prayer == b.prayer;
}

public int getAttackBonus(String type) {
    switch (type) {
        case "stab":
            return stab;
        case "slash":
            return slash;
        case "crush":
            return crush;
        case "magic":
            return magic;
        case "ranged":
            return ranged;
        default:
            return 0;
    }
}









}
