package com.ll.engine;

import com.ll.data.*;
import static com.ll.engine.RangedAmmo.*;
import static com.ll.data.Slot.*;

// Dizana's quiver carries the arrows, so the ammo SLOT is free for a
// blessing - the blowpipe treatment (field report 2026-08-07: the
// quiver "frees up the ammo slot and should be treated more like a
// blowpipe"). Wiki rule: when the ammo slot holds a non-ammunition item,
// the quiver's stored ammunition fires, with its full ranged strength.
// <p>The beam still picks the arrows IN the slot (right ammo per weapon,
// right dps); fillDpsNeutralSlots then relocates them onto the loadout's
// quiverAmmo field and lets the neutral sweep fill the freed slot with a
// blessing. {@link #strength} keeps every recompute honest - re-show
// paths price the relocated set identically to the pre-relocation one.
public class QuiverAmmo {

// A Dizana's quiver in the cape slot (uncharged/charged/blessed -
// all variants hold ammunition), or Dizana's max cape, which keeps the
// blessed quiver's perks (wiki; ISS-01M5T53FBMHVMJTDPS5ZW4WS50).
static boolean wearsQuiver(Kit kit) {
    Gear cape = kit.get(CAPE);
    return cape != null && (cape.norm.contains("dizana's quiver") || cape.norm.contains("dizana's max cape"));
}

// The quiver only holds arrows and bolts - a ballista's javelins and
// a blowpipe's darts stay where they are.
static boolean relocatable(Kit kit) {
    Gear ammo = kit.get(AMMO);
    Gear weapon = kit.weapon();
    return wearsQuiver(kit) && ammo != null && weapon != null && usesAmmo(weapon)
        && strengthApplies(ammo, weapon);
}

// The quiver's OWN conditional bonus (official model, verified
// 2026-08-21 across the Duke/Jad/Zuk tbow reports: a CHARGED or
// blessed quiver with applicable ammo grants +10 ranged accuracy
// and +1 ranged strength on top of everything - our chain counted
// only the stored arrows' stats and ran every quiver set low).
static boolean quiverBonusApplies(Kit kit) {
    Gear cape = kit.get(CAPE);
    if (cape == null) return false;
    String name = cape.norm;
    boolean charged = name.contains("blessed dizana's quiver") || name.contains("dizana's max cape")
        || (name.contains("dizana's quiver") && "charged".equals(cape.ver));
    if (!charged) return false;
    Gear weapon = kit.weapon();
    Gear ammo = kit.quiverAmmo != null ? kit.quiverAmmo : kit.get(AMMO);
    return usesAmmo(weapon) && strengthApplies(ammo, weapon);
}

// The quiver's ammunition when it is what fires: not while the ammo slot
// holds arrows the weapon can use - those fire, and the quiver's count
// for nothing (field report 2026-11-27: the slot strip's broad arrows
// were added to the quiver's seeking dragon arrows, max hit 101 for 84
// at Cerberus, and the set adopted the step). Nor for a weapon that
// cannot fire them (field report 2026-12-22: the weapon strip swapped a
// blowpipe onto a twisted bow set, the quiver's dragon arrows gave the
// darts +60 ranged strength, and the blowpipe took the card at Muspah).
static Gear fired(Kit kit) { return strengthApplies(kit.get(AMMO), kit.weapon()) || !strengthApplies(kit.quiverAmmo, kit.weapon()) ? null : kit.quiverAmmo; }

// The quiver-carried ammo's ranged strength - added beside
// BlowpipeDarts.strength in the max-hit chain, so the arrows count
// from the quiver exactly as they did from the slot.
static int strength(Kit kit) {
    Gear carried = fired(kit);
    return (carried == null ? 0 : carried.bonuses.rangedStrength) + (quiverBonusApplies(kit) ? 1 : 0);
}

// The quiver-carried ammo's ranged ACCURACY bonus - the quiver's
// extra slot is worn equipment, so its contents' full stats count
// (field report 2026-08-09: Seeking dragon arrows carry +20 ranged
// accuracy, and pricing only the strength made their relocation
// dps-negative, so the freed-slot blessing never happened).
static int accuracy(Kit kit) {
    Gear carried = fired(kit);
    return (carried == null ? 0 : carried.offensive.ranged) + (quiverBonusApplies(kit) ? 10 : 0);
}
}
