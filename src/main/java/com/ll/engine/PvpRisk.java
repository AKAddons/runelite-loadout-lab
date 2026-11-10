package com.ll.engine;

import static java.lang.Math.*;
import com.ll.data.*;
import java.util.*;
import lombok.*;
import static com.ll.engine.UntradeableDeathCosts.*;

// What a PvP death actually costs in a given set. Mechanics
// (wiki: Items Kept on Death + Trouver parchment, June 2026 rework,
// verified 2026-07-07): unskulled you keep your ks (3, 4 with
// Protect Item) most valuable items by GE/alch value; every other
// TRADEABLE is lost to the killer. UNTRADEABLES are kept outside the
// slot ranking but combat ones cost coins per death - a repair fee
// (category 2), the flat 500k mangle fee once trouver-locked
// (category 3), or the value of the tradeable component the killer
// receives - priced by UntradeableDeathCosts and summed into riskGp.
// The carried special attack weapon rides in the inventory, so it
// competes for kept slots exactly like worn gear and can displace a
// cheaper item into the lost pile.
public class PvpRisk {
// One worn untradeable and its per-death cost (repair/mangle fee).
@RequiredArgsConstructor
static class Charge {
    final Gear item;
    final long costGp;
}

public static class Assessment {
    // Total per-death cost: lost items + untradeable fees.
    public final long riskGp;
    // Most valuable losable items, kept on death - best first.
    // Includes convert-class untradeables (slayer helm, crystal):
    // protecting them prevents the component drop.
    public final List<Gear> kept;
    // Losable items beyond the kept slots - lost to the killer.
    public final List<Gear> lost;
    // Worn untradeables that cost coins on death regardless of
    // protection (break/mangle fees), biggest first.
    final List<Charge> untradeableCharges;
    // Display value per item id - a convert-class untradeable's
    // value is its component, not its (absent) GE price.
    final Map<Integer, Long> byId;

    Assessment(long riskGp, List<Gear> kept, List<Gear> lost, List<Charge> untradeableCharges, Map<Integer, Long> byId) {
        this.riskGp = riskGp;
        this.kept = kept;
        this.lost = lost;
        this.untradeableCharges = untradeableCharges;
        this.byId = byId;
    }

    public long valueOf(Gear item) {
        Long value = byId.get(item.id);
        return value == null ? item.getPriceOrZero() : value;
    }
}


// The PvP mode a world type implies: 0 off, 1 PvP world, 2 High
// Risk (wiki: all items lost there, Protect Item unusable).
public static int worldMode(boolean pvpWorld, boolean highRisk) { return highRisk ? 2 : pvpWorld ? 1 : 0; }

// Kept slots on a death under a PvP mode: 3, 4 with Protect Item,
// none on High Risk; -1 (unconstrained) when the mode is off. A
// PvP-world death outside the Wilderness keeps the same 3 (wiki:
// Items Kept on Death, the under-20 rules). Skulled the 3 are gone
// and Protect Item still adds its one (wiki, read 2026-11-09; field
// report 2026-11-05: the cap never knew the player was skulled).
public static int ks(int pvpMode, boolean protectItem, boolean skulled) {
    return pvpMode <= 0 ? -1 : pvpMode >= 2 ? 0 : (skulled ? 0 : 3) + (protectItem ? 1 : 0);
}

// The amulet of avarice keeps its wearer PERMANENTLY SKULLED: the
// default 3-item protection is gone (1 item with Protect Item). Maps
// the caller's kept-slot count onto the skulled reality; a count
// already skulled (0 or 1, the Skulled chip) stands as it is.
static int effectiveKeptSlots(Kit loadout, int ks) {
    if (ks < 3) return ks;
    Gear neck = loadout.get(Slot.NECK);
    if (neck != null && "amulet of avarice".equals(neck.lname)) return ks - 3;
    return ks;
}

// The carried spec weapon is already on the character (the same
// item id sits in a worn slot) - it must be counted ONCE.
static boolean alreadyWorn(Kit loadout, Gear spec) {
    if (spec == null) return false;
    for (Gear worn : loadout.getGear().values()) if (worn != null && worn.id == spec.id) return true;
    return false;
}

public static Assessment assess(Kit loadout, Gear cspec, int ks) {
    // The protection pool: everything that would be LOST unprotected -
    // tradeables at GE value, convert-class untradeables (slayer helm,
    // crystal, treads...) at their component value. Break/mangle fees
    // apply regardless of protection and never occupy a slot.
    List<Gear> pool = new ArrayList<>();
    List<Charge> charges = new ArrayList<>();
    Map<Integer, Long> byId = new HashMap<>();
    for (Gear item : loadout.getGear().values()) sort(item, pool, charges, byId);
    // A spec weapon that is ALREADY WORN is the same physical item -
    // wielding what you spec with is normal, but charging the death
    // for it twice is not (field report 2026-08-22: the Accursed
    // sceptre appeared twice in one lost list).
    if (!alreadyWorn(loadout, cspec)) sort(cspec, pool, charges, byId);
    pool.sort(Comparator.comparingLong((Gear g) -> byId.getOrDefault(g.id, 0L)).reversed());
    charges.sort(Comparator.comparingLong((Charge c) -> c.costGp).reversed());
    int keep = max(0, effectiveKeptSlots(loadout, ks));
    List<Gear> kept = new ArrayList<>(pool.subList(0, min(keep, pool.size())));
    List<Gear> lost = new ArrayList<>(pool.subList(min(keep, pool.size()), pool.size()));
    long risk = 0;
    for (Gear item : lost) risk += byId.getOrDefault(item.id, 0L);
    for (Charge charge : charges) risk += charge.costGp;
    return new Assessment(risk, kept, lost, charges, byId);
}

// The riskGp of assess() alone, without building the kept/lost lists,
// the value map, or sorting - the beam search calls this per candidate
// set, where the full assessment allocated its way to the top of the
// profile. Identity: riskGp = (pool total - top ks pool values)
// + fees; ties in the value ranking cannot change either sum.
public static long riskGp(Kit loadout, Gear cspec, int ks) {
    int keep = max(0, effectiveKeptSlots(loadout, ks));
    // The largest `keep` pool values seen so far, ascending (top[0] is
    // the smallest of them); a worn set is at most 11 items + the spec.
    long[] top = new long[min(keep, 12)];
    int topCount = 0;
    long poolTotal = 0;
    long fees = 0;
    Slot[] slots = Slot.values();
    for (int i = 0; i <= slots.length; i++) {
        // The worn slots, then the carried spec weapon under the same
        // single-count rule as assess() - the beam's filter must price a
        // death identically to the line the card shows.
        Gear item = i < slots.length ? loadout.get(slots[i]) : alreadyWorn(loadout, cspec) ? null : cspec;
        long value = poolValue(item);
        if (value < 0) {
            // Mirror sort(): the fee is gp cost PLUS rebuild friction,
            // so the beam's risk filter feels the errand too.
            fees += costFor(item) + frictionFor(item);
            continue;
        }
        poolTotal += value;
        topCount = offerTop(top, topCount, value);
    }
    long keptTotal = 0;
    for (int i = 0; i < topCount; i++) keptTotal += top[i];
    return poolTotal - keptTotal + fees;
}

// True when this set would leave a MUST-PROTECT item unprotected (in the
// lost pile / paying a fee). Must-protect covers two sources, unified in
// one pass: engine friction (curated frictionGp - the salve line, imbued
// rings/masks, which risk-constrained optimization rejects outright
// unless a kept slot protects them) and the player's own "only bring if
// protected on death" flag (protectIds - a plain tradeable they
// refuse to risk). A PINNED item is the player's explicit pick and never
// vetoes the set (its risk still counts).
// <p>Lean on purpose - the beam calls this per candidate set, and an
// assess()-based version would build and sort the full kept/lost profile
// per trial. Same semantics, asserted against assess() in PvpRiskTest:
// a non-poolable must-protect item is a Charge no matter what is
// protected; a poolable (convertible) one is at risk only when it ranks
// OUTSIDE the kept slots under assess()'s stable value-descending order
// (count of strictly-greater values, plus equal values earlier in pool
// order). The friction-only no-flag case is the old risksRebuild(), now
// a test-local delegate in PvpRiskTest.
static boolean risksUnprotected(Kit loadout, Gear cspec,
    int ks, Set<Integer> pinnedIds, Set<Integer> protectIds) {
    boolean anyProtected = mustProtect(cspec, pinnedIds, protectIds);
    for (Slot slot : Slot.values()) anyProtected |= mustProtect(loadout.get(slot), pinnedIds, protectIds);
    if (!anyProtected) return false;
    // Pool values in assess()'s pool order: worn slots, then the spec.
    // A worn set is at most 11 items + the carried spec weapon.
    long[] values = new long[12];
    int count = 0;
    // Bit i set = pool item i is an unpinned must-protect item.
    int frictionAt = 0;
    Slot[] slots = Slot.values();
    for (int i = 0; i <= slots.length; i++) {
        // The worn slots, then the spec weapon under the SAME single-count
        // rule as assess() and riskGp() (found by the pre-release
        // adversarial pass 2026-08-22): a spec weapon already wielded is
        // one physical item. Counting it twice here pushed protect-only
        // gear past the kept slots and made the beam veto sets the card
        // shows as fully protected - the display-vs-beam divergence this
        // rule exists to prevent.
        Gear item = i < slots.length ? loadout.get(slots[i]) : alreadyWorn(loadout, cspec) ? null : cspec;
        int fate = offerRebuild(item, values, count, pinnedIds, protectIds);
        if (fate < 0) return true; // unpinned non-poolable must-protect: never kept
        frictionAt |= (fate & 1) << count;
        count += fate >> 1;
    }
    if (frictionAt == 0) return false;
    int keep = max(0, effectiveKeptSlots(loadout, ks));
    for (int i = 0; i < count; i++) {
        if ((frictionAt & (1 << i)) == 0) continue;
        int ahead = 0;
        for (int j = 0; j < count; j++) if (values[j] > values[i] || (values[j] == values[i] && j < i)) ahead++;
        if (ahead >= keep) return true; // ranks outside the kept slots - lost, rebuild due
    }
    return false;
}

// An unpinned item the set is required to protect - engine friction
// (salve line) OR the player's protect-only flag.
static boolean mustProtect(Gear item, Set<Integer> pinnedIds, Set<Integer> protectIds) {
    if (item == null || pinnedIds.contains(item.id)) return false;
    return frictionFor(item) > 0 || protectIds.contains(item.id);
}

// risksUnprotected's per-item step. Returns -1 when the item is an
// UNPINNED non-poolable must-protect item (instant veto - it can never
// ride a kept slot); otherwise a two-bit code: bit1 = "joined the pool
// at values[count]", bit0 = "and is an unpinned must-protect item"
// (0 = not poolable, contributes nothing).
static int offerRebuild(Gear item, long[] values, int count, Set<Integer> pinnedIds, Set<Integer> protectIds) {
    if (item == null) return 0;
    long value = poolValue(item);
    boolean protect = mustProtect(item, pinnedIds, protectIds);
    if (value < 0) {
        // Mirror sort(): non-poolable items become Charges (fees apply
        // regardless of protection) - a must-protect one is a veto.
        return protect ? -1 : 0;
    }
    values[count] = value;
    return protect ? 3 : 2;
}

// This item's protection-pool value: tradeables at GE price,
// convert-class untradeables at their component value. -1 means the
// item is not poolable - absent, destroyed-on-death, fee-class, or a
// costless untradeable; for those, costFor() is the per-death fee
// (0 except the destroyed/fee classes). Shared classification for
// assess() and the lean riskGp().
static long poolValue(Gear item) {
    if (item == null) return -1; // costFor(null) == 0
    if (dod(item)) return -1; // always a charge, never poolable
    if (item.tradeable) return item.getPriceOrZero();
    long cost = costFor(item);
    if (cost <= 0) return -1; // costs nothing either way
    // Convertibles ride the kept-slot pool at component value PLUS the
    // rebuild friction (imbued rings: killer gets the base ring, the
    // victim still owes a re-imbue visit) - raising both their loss
    // price and their protection priority.
    return isConvertible(item) ? cost + frictionFor(item) : -1;
}

// Insert value into the ascending top-N array; returns the new count.
static int offerTop(long[] top, int count, long value) {
    if (top.length == 0) return 0;
    if (count < top.length) {
        int i = count;
        while (i > 0 && top[i - 1] > value) {
            top[i] = top[i - 1];
            i--;
        }
        top[i] = value;
        return count + 1;
    }
    if (value <= top[0]) return count;
    int i = 1;
    while (i < top.length && top[i] < value) {
        top[i - 1] = top[i];
        i++;
    }
    top[i - 1] = value;
    return count;
}

// Losable items join the protection pool; the rest accrue fees.
// Classification lives in poolValue() - shared with the lean riskGp().
static void sort(Gear item, List<Gear> pool, List<Charge> charges, Map<Integer, Long> byId) {
    if (item == null) return;
    long value = poolValue(item);
    if (value >= 0) {
        pool.add(item);
        byId.put(item.id, value);
        return;
    }
    if (dod(item)) {
        // Crumbles to dust on ANY death - protection cannot save it,
        // so it never enters the pool; the replacement cost always applies.
        charges.add(new Charge(item, costFor(item)));
        return;
    }
    long cost = costFor(item);
    long friction = frictionFor(item);
    if (cost > 0 || friction > 0 || categoryFor(item) >= 2) {
        // Breakers charge their gp cost PLUS the curated rebuild
        // friction (the salve line: gp-free but a real errand chain) -
        // so the risk total and the risk cap feel the loss and a
        // "free reclaim" item can never ride into a low-risk set
        // unnoticed (field request).
        charges.add(new Charge(item, cost + friction));
    }
}

}
