package com.ll.engine;

import com.ll.data.Mob;

/** Style-level immunity, independent of the weapon - a test probe of the
 * immunity data (it left main source in slim 5: nothing there asked it). */
public final class Immunity {
    private Immunity() {
    }

    public static boolean styleImmune(Mob monster, Style style) {
        if (monster == null) return false;
        // Tables-driven immunity (synthetic group variants - the tormented
        // demon shield phases): the attribute wins before the id lists.
        if (monster.is(Mechanics.IMMUNE_ATTR[style.ordinal()])) return true;
        switch (style) {
            case MAGIC: return Mechanics.IMMUNE_MAGIC.contains(monster.getId());
            case RANGED: return Mechanics.IMMUNE_RANGED.contains(monster.getId());
            case MELEE: return Mechanics.IMMUNE_MELEE.contains(monster.getId()) && !Mechanics.ZULRAH.contains(monster.getId());
            default: return false;
        }
    }
}
