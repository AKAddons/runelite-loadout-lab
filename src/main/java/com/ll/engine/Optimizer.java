// Derived from guccifurs/best-dps (BSD-2-Clause, Copyright (c) 2026, Noid) - see licenses/best-dps-LICENSE.
package com.ll.engine;

import lombok.*;
import com.ll.data.*;
import java.util.*;
import com.ll.engine.Incoming.Prepared;
import static com.ll.data.Slot.*;
import static com.ll.engine.CandidateMode.*;
import static com.ll.engine.Style.*;
import static com.ll.engine.Dragonfire.*;
import static com.ll.engine.GwdProtection.*;
import static com.ll.engine.Mechanics.*;
import static com.ll.engine.PvpRisk.*;
import static com.ll.engine.RangedAmmo.*;
import static com.ll.engine.UntradeableDeathCosts.*;
import java.util.function.Predicate;
import com.google.gson.JsonElement;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import static com.ll.engine.VampyreRules.*;
import static java.util.Comparator.*;
import static com.ll.engine.Calc.*;
import static java.lang.Math.*;

public class Optimizer {
static final int SLOT_LIMIT = 10;
static final int WEAPON_LIMIT = 24;
static final int BEAM_WIDTH = 96;
// Risk-capped hunts reserve beam slots for the LOWEST-RISK partials:
// score-only pruning kept only expensive high-dps lines, all of which
// bust the cap once the late slots land, and the beam died returning
// no set at all while a cheap compliant one existed (field bug
// 2026-07-18: KBD magic went empty after excluding the anti-dragon
// shield - the mystic/battlestaff line was pruned at slot two).
static final int RISK_RESERVE = 8;
// Beam evaluation order: high-impact slots first so pruning is informed,
// and BODY immediately before LEGS so paired set bonuses (crystal armour
// with the bofa) compound before the cut - with them apart, a lone
// crystal body ranked below raw-stat bodies and was pruned before the
// legs could complete the set (the slayer-helm-on regression).
static Slot[] SLOTS = {
    AMMO, BODY, LEGS, HEAD, NECK, HANDS, SHIELD, CAPE, FEET, RING };

Calc calculator = new Calc();

// DPS-neutral set polish: fill empty slots AND upgrade filled ones to
// higher-utility stat ties - prefer prayer bonus, then total defensive
// bonuses. A candidate survives only if the recomputed DPS did not drop
// (negative style bonuses can cost accuracy). Candidates respect the
// request's owned/budget mode - so a best-owned set only draws from the
// bank, the game-best set from everything.
// <p>The filled-slot upgrade exists because the BEAM cannot promise the
// best of an exact DPS tie: its width cut breaks ties on cost, so a
// cheap-but-flimsy body (blood moon) could starve the Torva branch out
// of the search entirely (field report). Repairing the DISPLAYED set
// here is deterministic and cannot disturb the search.
public Result fillDpsNeutralSlots(Tables data, Req request, Result result) {
    if (result == null) return null;
    var pass = new Pass(data, request);
    // Dizana's quiver carries the arrows (field report 2026-08-07):
    // relocate them BEFORE the sweep so the freed ammo slot is filled
    // like any other dps-neutral slot. Shared with the roster shown-set
    // post-pass; the neutral guard inside verifies the move.
    Result current = relocateQuiverAmmo(data, request, result);
    // Near-ties (Andrew 2026-10-20: the Mythical cape's 0.1% over the
    // fire cape): prayer and defence may cost up to 0.5% of the SET.
    double floor = result.net * 0.995;
    for (Slot slot : Slot.values()) current = fillSlot(data, request, current, slot, pass, floor);
    return current;
}

// The per-request constants a display pass reads: the spell scratch,
// the risk guard, the dragonfire lock and the required-gear slots.
static class Pass {
    SpellContext spells;
    Guard risk;
    boolean dfs;
    Map<Slot, Set<Integer>> required;

    Pass(Tables data, Req request) {
        spells = new SpellContext(request, spellsFor(data, request));
        risk = Guard.of(data, request);
        dfs = shieldRequired(request);
        required = RequiredGear.requiredIds(request.monster, data, request.waivers);
    }
}

// GWD protection, worn when it is free (ISS-01M5G9KPDQWBR014Z10F79B29T,
// Andrew 2026-10-21: "worn when DPS-free"): each route god the shown set
// does not yet cover may take a non-weapon slot with one of its items -
// cheapest first - when the swap keeps DPS, is legal, spends no budget
// and uncovers no other route god. Whatever stays uncovered is carried
// (carriedGodItems).
public Result wearGodItems(Tables data, Req request, Result result, List<String> gods) {
    if (result == null || gods.isEmpty()) return result;
    var pass = new Pass(data, request);
    Result current = result;
    for (String god : gods) {
        var before = coveredGods(current.kit);
        if (before.contains(god)) continue;
        before.retainAll(gods);
        List<Gear> options = keep(data.gearItems, item ->
            godsOf(item).contains(god) && item.slot != WEAPON && legalProtection(data, request, item));
        options.sort(comparingLong(Gear::cost));
        for (Gear item : options) {
            Slot slot = item.slot;
            Gear weapon = current.kit.weapon();
            Gear worn = current.kit.get(slot);
            if (request.pinnedFor(slot) != null || (slot == SHIELD && weapon != null && weapon.twoh)
                || (slot == AMMO && !compatible(item, weapon)) || (pass.dfs && slot == SHIELD && !wards(item))
                || (pass.required.containsKey(slot) && worn != null && pass.required.get(slot).contains(worn.id)
                    && !pass.required.get(slot).contains(item.id)) || (request.candidateMode != ALL_STANDARD
                    && budgetCost(request, item) > budgetCost(request, worn))) {
                continue;
            }
            Kit trial = current.kit.with(slot, item);
            var after = coveredGods(trial);
            if (!after.containsAll(before) || !after.contains(god)) continue; // would uncover another route god
            if (pass.risk != null && pass.risk.exceedsCap(trial, null)) continue;
            if (request.setRules != null && !request.setRules.holds(trial)) continue;
            Result candidate = bsr(request, trial, pass.spells);
            if (candidate == null || candidate.net < current.net - 1e-9) continue; // protection is worn only when it costs nothing
            current = candidate.withPurchaseCost(current.purchaseCost);
            break;
        }
    }
    return current;
}

// The GWD protection to CARRY (worn on the way in, swapped off for the
// fight): one item per route god the worn set leaves uncovered - owned
// (or allowed by the request's mode) first, an item covering several
// uncovered gods next, then the cheapest. With none allowed, the
// cheapest standard item is suggested so the trip is never unprotected.
public List<Gear> carriedGodItems(Tables data, Req request, Kit worn, List<String> gods) {
    Set<String> missing = new LinkedHashSet<>(gods);
    missing.removeAll(coveredGods(worn));
    List<Gear> carried = new ArrayList<>();
    while (!missing.isEmpty()) {
        Gear pick = null;
        boolean pa = false;
        int pc = 0;
        for (Gear item : data.gearItems) {
            Set<String> covers = new HashSet<>(godsOf(item));
            covers.retainAll(missing);
            if (covers.isEmpty() || !eligible(data, request, item)) continue;
            boolean allowed = allowedByMode(request, item);
            boolean better = pick == null || (allowed && !pa) || (allowed == pa && covers.size() > pc)
                || (allowed == pa && covers.size() == pc && item.cost() < pick.cost());
            if (better) {
                pick = item;
                pa = allowed;
                pc = covers.size();
            }
        }
        if (pick == null) break;
        carried.add(pick);
        missing.removeAll(godsOf(pick));
    }
    return carried;
}

// The slot ladder's raw material (ISS-01M5GE9EJSX6YWCKMSYEWKZ132): every
// eligible item put into ONE slot of the shown set, the rest fixed - a
// two-hander evicts the shield, a weapon the worn ammo does not fit
// brings its own best usable ammo, the dragonfire
// shield and required-gear locks hold. Ownership is left to the caller
// (any item may be a step up; only owned ones are steps down).
public List<Result> slotSwaps(Tables data, Req request, Result shown, Slot slot) {
    List<Result> swaps = new ArrayList<>();
    if (shown == null) return swaps;
    var pass = new Pass(data, request);
    Kit base = shown.kit;
    Gear worn = base.get(slot);
    Gear weapon = base.weapon();
    for (Gear item : data.items(slot)) {
        if ((worn != null && item.id == worn.id) || !eligible(data, request, item)
            || (slot == WEAPON && (!item.isWeaponFor(request.style) || (pass.dfs && item.twoh)))
            || (slot == SHIELD && weapon != null && weapon.twoh)
            // Beside a quiver that carries the arrows the ammo slot's steps
            // are blessings, as in fillSlot - never a second stack of arrows.
            || (slot == AMMO && !(base.quiverAmmo != null ? passiveForQuiver(item) : compatible(item, weapon)))
            || (pass.dfs && slot == SHIELD && !wards(item))
            || (pass.required.containsKey(slot) && !pass.required.get(slot).contains(item.id))) {
            continue;
        }
        Kit swapped = base.with(slot, item);
        if (slot == WEAPON && item.twoh) swapped = swapped.with(SHIELD, null);
        // A weapon whose ammo the set does not carry (bowfa -> twisted
        // bow, twisted bow -> bowfa) comes with the best ammo the
        // request may use for it - otherwise it could never be a step
        // (Andrew 2026-10-21: "using a bowfa and it's not offering any
        // higher weapons").
        List<Gear> ao = new ArrayList<>();
        if (slot == WEAPON && !compatible(base.get(AMMO), item)) {
            if (compatible(null, item)) ao.add(null);
            ao.addAll(candidates(data, request, AMMO, SLOT_LIMIT, item));
            if (ao.isEmpty()) continue;
        } else ao.add(slot == AMMO ? item : base.get(AMMO)); // the AMMO slot keeps ITS candidate: the worn arrow here emptied the quiver of a member wearing none (field report 2026-11-01, the Archive roster)
        // A one-hander competes as weapon + offhand against the
        // two-handers (Andrew 2026-10-22: "evaluate the weapon + shield as
        // one slot because it competes directly against the 2h options"):
        // it brings the best shield the request may use - re-picked per
        // weapon, the dragonfire and required-shield locks held.
        List<Gear> shieldOptions = new ArrayList<>();
        boolean pairsShield = slot == WEAPON && !item.twoh;
        if (pairsShield) {
            for (Gear shield : candidates(data, request, SHIELD, SLOT_LIMIT, null)) {
                // The pool's null is "no shield" - the fallback below covers it.
                if (shield == null || (pass.dfs && !wards(shield))
                    || (pass.required.containsKey(SHIELD) && !pass.required.get(SHIELD).contains(shield.id))) {
                    continue;
                }
                shieldOptions.add(shield);
            }
        }
        if (shieldOptions.isEmpty() || request.setRules != null) {
            // Two-handers clear it above; other slots keep the worn one.
            // Under a task's rules a one-hander may keep it too: the pool
            // is only the top few by score, and a strict rule can refuse
            // them all (weight <= 0 lost every one-hander without this).
            shieldOptions.add(swapped.get(SHIELD));
        }
        Result best = null;
        for (Gear ammo : ao) {
            for (Gear shield : shieldOptions) {
                // A fresh set per trial (the quiver's carried ammo rides
                // each copy). A step keeps the task's rules (Andrew
                // 2026-10-30: "Yes, filter them"), per trial: a weapon
                // whose best shield breaks one comes with one that keeps it.
                Kit trial = swapped.with(AMMO, ammo).with(SHIELD, shield);
                if (request.setRules != null && !request.setRules.holds(trial)) continue;
                Result result = bsr(request, trial, pass.spells);
                if (result != null && (best == null || result.net > best.net)) best = result;
            }
        }
        if (best != null) swaps.add(best);
    }
    return swaps;
}

// The owned bow or crossbow the search would pick if it had ammunition
// (field report 2026-12-22: an owned twisted bow never the pick, and the
// card gave no reason). The player owns nothing it fires, so it dropped
// out of the search; excluded ammunition is still ammunition owned. The
// answer is a second search with that ammunition pretend-owned, run only
// when such a bow exists; the answer is the bow's name.
public String unfed(Tables data, Req request) {
    var fed = new HashSet<>(request.dreamItems);
    var bows = new ArrayList<Gear>();
    if (request.style == RANGED) for (Gear bow : data.items(WEAPON)) if (request.oi.owns(bow.id) && usesAmmo(bow)) {
        var fits = keep(data.items(AMMO), ammo -> strengthApplies(ammo, bow));
        if (fits.stream().noneMatch(ammo -> request.oi.owns(ammo.id)) && bows.add(bow)) for (Gear ammo : fits) fed.add(ammo.id);
    }
    if (bows.isEmpty()) return null;
    var best = optimize(data, request.withDreamItems(fed));
    return best.isEmpty() || !bows.contains(best.get(0).kit.weapon()) ? null : best.get(0).kit.weapon().name;
}

static boolean legalProtection(Tables data, Req request, Gear item) {
    return eligible(data, request, item) && allowedByMode(request, item);
}

// The four checks every pool shares: standard gear, not an ornament/
// locked/degraded variant (the base item stands in for those), not
// excluded, and equippable at the request's levels and quests.
public static boolean eligible(Tables data, Req request, Gear item) {
    return item.standardGear && !data.isVariant(item.id) && !request.isExcluded(item.id)
        && request.rp.canWear(item)
        && (request.setRules == null || request.setRules.allows(item));
}

// The dps-neutral fill for ONE slot: swap in the highest-utility item
// that does not cost dps (or fill an empty slot), honouring budget,
// risk, dragonfire/required-protection locks. Extracted so the roster
// quiver relocation can fill just the freed ammo slot without the whole
// sweep (field report 2026-08-09: rosters kept the arrow in the ammo
// slot because the roster path never ran the sweep).
Result fillSlot(Tables data, Req request, Result current, Slot slot, Pass pass, double floor) {
    // A pinned slot is the player's explicit choice - never swapped.
    if (slot == WEAPON || request.pinnedFor(slot) != null) return current;
    Gear weapon = current.kit.weapon();
    if (slot == SHIELD && weapon != null && weapon.twoh) return current;
    Gear worn = current.kit.get(slot);
    // Only a strictly better utility can justify touching the slot.
    long wornUtility = worn == null ? 0 : utilityScore(request, worn);
    long wornDamage = damageBonus(request, worn);
    List<Gear> options = new ArrayList<>();
    for (Gear item : data.items(slot)) {
        if (!eligible(data, request, item) || utilityScore(request, item) <= wornUtility
            // Never TRADE DAMAGE for utility: a dps-neutral swap that
            // drops the style's damage bonus tank-ified a max-dps set
            // (proselyte legs displacing blood moon on a floored tie).
            // Torva-over-blood-moon still passes: it GAINS strength.
            || damageBonus(request, item) < wornDamage
            // And never SPEND the budget on a dps-neutral upgrade swap
            // (game best has no budget - its ceiling swap is exempt).
            || (worn != null && request.candidateMode != ALL_STANDARD
                && budgetCost(request, item) > budgetCost(request, worn)) || !allowedByMode(request, item)
            || (slot == AMMO && !compatible(item, weapon) && !(current.kit.quiverAmmo != null && passiveForQuiver(item)))
            // Dragonfire gear mode: never swap the protection away.
            || (pass.dfs && slot == SHIELD && !wards(item))
            // Same for a worn required-protection item (mirror
            // shield, earmuffs): only acceptable swaps may touch it.
            || (pass.required.containsKey(slot) && worn != null && pass.required.get(slot).contains(worn.id)
                && !pass.required.get(slot).contains(item.id))) {
            continue;
        }
        options.add(item);
    }
    // Collapse stat-clone families first (explorer's ring tiers, god
    // book analogs) so the owned version represents its clones and
    // the try cap is spent on genuinely different items.
    options = dedupe(options, request);
    options.sort(comparingLong((Gear item) -> utilityScore(request, item)).reversed());
    int tried = 0;
    for (Gear item : options) {
        // Swap accounting: the replaced item's spend comes back.
        int cost = (int) min(Integer.MAX_VALUE, (long) current.purchaseCost - budgetCost(request, worn)
                + budgetCost(request, item));
        if (!withinBudget(request, cost)) continue;
        // Slot legality (field report 2026-08-15: the Eclipse Moon BiS
        // wore Scythe + Avernic defender) is settled by the guards above:
        // a shield never joins a two-handed weapon, and the weapon slot
        // is never filled. The quiver's carried arrows ride every trial
        // (with() carries them), or the recompute would lose their
        // strength and reject the swap.
        Kit trial = current.kit.with(slot, item);
        // Risk rejections must not consume tries: in risk mode the
        // top utility items are exactly the expensive gear the
        // budget rejects, and the free tier (god books, diary
        // boots) sits below them - it starved behind the cap.
        if (pass.risk != null && pass.risk.vetoes(trial, null)) continue;
        if (request.setRules != null && !request.setRules.holds(trial)) continue;
        if (++tried > 12) break;
        Result candidate = bsr(request, trial, pass.spells);
        if (candidate == null || candidate.net < min(floor, current.net) - 1e-9) continue;
        // A dps-NEUTRAL utility swap must not displace gear that is
        // stronger for this style (field report 2026-08-12: Virtus
        // robe top, +2 prayer, replaced Ancestral robe top on Vorkath
        // because the 1% magic damage gap vanished into max-hit
        // truncation). Utility is only free when nothing offensive is
        // given up; a strictly better dps still wins outright.
        boolean neutral = candidate.net <= current.net + 1e-9;
        if (neutral && worn != null && worn.roughScore(request.style, request.praying()) > item.roughScore(request.style, request.praying())) continue;
        current = candidate.withPurchaseCost(cost);
        break;
    }
    return current;
}

// Relocate a bow's arrows into a worn Dizana's quiver and fill the
// freed ammo slot with a blessing - the quiver-only slice of
// fillDpsNeutralSlots, for the roster shown sets (field report
// 2026-08-09: a roster BiS kept the arrow in the ammo slot instead of
// Rada's, because the roster path never ran the full sweep). Returns
// the input unchanged when no relocation applies, so it is safe on
// every shown set.
public Result relocateQuiverAmmo(Tables data, Req request, Result result) {
    if (result == null || !QuiverAmmo.relocatable(result.kit)) return result;
    var pass = new Pass(data, request);
    Kit worn = result.kit;
    Kit relocated = worn.with(AMMO, null).withQuiverAmmo(worn.get(AMMO));
    Result moved = bsr(request, relocated, pass.spells);
    if (moved == null || moved.net < result.net - 1e-9) return result; // relocation must be dps-neutral, or leave it
    moved = moved.withPurchaseCost(result.purchaseCost);
    return fillSlot(data, request, moved, AMMO, pass, moved.net);
}

// Mandatory utility (Zulrah recoil): when the fight requires an item
// class the dps ranking would never pick, swap in the least-costly
// satisfying option - ring slot vs feet slot compared on the full
// set's dps. Runs after the main search; when nothing satisfying is
// accessible the set is returned unchanged (the monster note warns).
public Result ensureRequiredUtility(Tables data, Req request, Result result) {
    if (result == null || !RequiredUtility.requiresRecoil(request.monster) || RequiredUtility.hasRecoil(result.kit)
        // A pinned ring is the player's explicit pick - the forced
        // recoil swap must not override it.
        || request.pinnedFor(RING) != null) {
        return result;
    }
    var sc = new SpellContext(request, spellsFor(data, request));
    Result best = null;
    for (Gear candidate : RequiredUtility.recoilCandidates(data, request)) {
        // The quiver's carried arrows ride the swap (with() carries
        // them), or the recoil trial silently sheds their strength and
        // accuracy (found 2026-08-09: the roster golden halved at Zulrah
        // when the relocate-then-recoil chain dropped the quiver ammo).
        Result swapped = bsr(request, result.kit.with(candidate.slot, candidate), sc);
        if (swapped != null && (best == null || swapped.net > best.net)) best = swapped.withPurchaseCost((int) min(Integer.MAX_VALUE, (long) result.purchaseCost + budgetCost(request, candidate)));
    }
    return best == null ? result : best;
}

// The beam's objective: pure dps, with a tiny attack-roll nudge.
// The slots of a shown set where some game candidate beats the worn
// item with every other slot fixed: the gold border does not stand
// there (Andrew, field 2026-09-27: an occult on a Fire Bolt card,
// bordered because the game-best Shadow wears one). The weapon and
// protective requirements are never contested.
public Set<Slot> beatenSlots(Tables data, Req own, Req game, Result shown) {
    Set<Slot> beaten = EnumSet.noneOf(Slot.class);
    var pass = new Pass(data, own);
    Kit worn = shown.kit;
    Result base = bsr(own, worn, pass.spells);
    for (Slot slot : worn.getGear().keySet()) {
        if (base == null || slot == WEAPON || pass.required.containsKey(slot) || slot == SHIELD && pass.dfs) continue;
        for (Gear item : candidates(data, game, slot, SLOT_LIMIT, worn.weapon())) {
            Result swapped = bsr(own, worn.with(slot, item), pass.spells);
            if (swapped != null && swapped.net > base.net + 1e-6) {
                beaten.add(slot);
                break;
            }
        }
    }
    return beaten;
}

// The beam's objective. Pure dps (with a tiny attack-roll nudge) by
// default; with a defense weight the score becomes dps - weight *
// incoming dps, so the beam walks the offence/defence frontier the
// defensive modes sweep (restored from 491b6c0, ISS-01M5G5CZC9SK46499FACRSJ8ZT).
static double beamScore(Req request, Result score, Kit kit, Prepared incoming) {
    double value = score.net + score.ar * 1e-9;
    if (incoming != null) value -= request.defenseWeight * incoming.tot(kit);
    return value;
}

// The style's damage-driving bonus (melee strength / ranged strength /
// magic damage) of an item's or a set's bonuses.
static long damageBonus(Style style, Stats bonuses) {
    switch (style) {
        case RANGED:
            return bonuses.rangedStrength;
        case MAGIC:
            return bonuses.magicDamage;
        case MELEE:
        default:
            return bonuses.strength;
    }
}

// An item's damage bonus (0 for an empty slot). A DPS-neutral fill
// swap must never REDUCE it.
static long damageBonus(Req request, Gear item) {
    return item == null ? 0 : damageBonus(request.style, item.bonuses);
}

// Prayer first while the player is praying (Req.praying), then the sum
// of defensive bonuses - of an item, or of the whole set.
static long utility(Req request, Stats bonuses, Stats defensive) {
    return (request.praying() ? bonuses.prayer * 1000L : 0) + (defensive.stab + defensive.slash
        + defensive.crush + defensive.magic + defensive.ranged);
}

static long utilityScore(Req request, Gear item) { return utility(request, item.bonuses, item.defensive); }

// The set's total damage bonus for the style - the FIRST DPS-tie
// breaker. On a floored DPS tie prefer the set that carries more raw
// damage bonus (the stat that almost mattered): blood moon legs (+str)
// over proselyte (a pure-prayer tank leg), and torva (+6 str) over blood
// moon (+4). Only when damage ties (helms with zero offence: slayer helm
// vs bare black mask) does setUtility decide on defence.
static long setDamageBonus(Req request, Kit kit) {
    return damageBonus(request.style, kit.bonuses);
}

// utilityScore at the SET level - the SECONDARY DPS-tie breaker (after
// setDamageBonus). Field bug: the slayer helmet and the bare black mask
// tie EXACTLY on DPS (same on-task multiplier, zero offence each) AND on
// damage bonus (zero), so this decides on defence. Same DPS, same risk,
// same damage: prefer the set that protects better.
static long setUtility(Req request, Kit kit) { return utility(request, kit.bonuses, kit.defensive); }

// TERTIARY DPS-tie breaker, after setUtility: the set's damage bonuses
// across ALL styles. Field bug: the Avernic treads ornament variants
// tie exactly on the magic tab (same magic damage, same defence, zero
// prayer), so the (et) kit could displace the strictly-dominating
// (max) - data order decided. When everything the style cares about
// ties, prefer the set that is better everywhere else.
static long setCrossStyleDamage(Kit kit) {
    return kit.bonuses.strength + kit.bonuses.rangedStrength + kit.bonuses.magicDamage;
}

public List<Result> optimize(Tables data, Req request) {
    if (request.monster == null || request.style == null || request.getLevels() == null) return List.of();
    if (request.style == ANY) return optimizeAny(data, request);
    // A task's one style (Mage of the Ruins): every other style has no set.
    Rules rules = request.setRules;
    if (rules != null && !rules.allowsStyle(request.style)) return List.of();
    var results = optimize(data, request, preparePools(data, request));
    // The fold-in doubles the search, so it runs only where its
    // mechanism exists: the salve amulet (undead-only) is the one
    // bonus that DOMINATES the exclusive slayer-helm boost and
    // steers the beam into a helm branch it should not take. On
    // non-undead tasks the helm bonus is strictly the best head -
    // the beam cannot go backwards - and the shadow optimize was
    // pure cost (field report 2026-08-14: a task-only Sire roster
    // ground for minutes once on-task became always-on).
    return request.onTask && request.monster != null && request.monster.is("undead")
        ? guaranteeTaskMonotone(data, request, results) : results;
}

// Being on a slayer task can only ADD an option - the imbued slayer
// helm's accuracy bonus - so the on-task best set must never score below
// the off-task best (field-reported invariant). The beam is a heuristic
// and can break this: on an UNDEAD slayer target the salve amulet's
// bonus DOMINATES the exclusive slayer-helm bonus, so the helm is never
// actually worn in the optimum, yet its candidate boost steers the beam
// into a slayer-helm branch and prunes the raw-stat head the salve set
// wants. No beam ORDER fixes this in general (reordering just relocates
// the violation). The guarantee: the off-task optimum is always legal
// on task at the same dps, so fold the off-task search in and re-rank.
// Off-task sets never wear a bonus helm, so their dps is task-invariant
// (no recompute needed).
List<Result> guaranteeTaskMonotone(Tables data, Req request, List<Result> onTask) {
    Req offRequest = request.withSlayerTask(false);
    var ot = optimize(data, offRequest, preparePools(data, offRequest));
    if (ot.isEmpty()) return onTask;
    List<Result> merged = new ArrayList<>(onTask);
    Set<String> seen = new HashSet<>();
    for (Result r : onTask) seen.add(signature(r.kit));
    for (Result r : ot) if (seen.add(signature(r.kit))) merged.add(r);
    merged.sort(ranking(request, Map.of(), Map.of()));
    return limit(merged, request);
}

// The result order: the (weighted) dps, the attack roll, less risk,
// then the set tie-breakers - damage bonus, utility, cross-style damage
// - and the purchase cost. The maps are per-result overrides (empty
// when the run has none).
static Comparator<Result> ranking(Req request, Map<Result, Double> weighted, Map<Result, Long> risk) {
    return comparingDouble((Result r) -> weighted.getOrDefault(r, r.net)).reversed()
        .thenComparing(comparingLong(Result::getAr).reversed()) .thenComparingLong(r -> risk.getOrDefault(r, 0L))
        .thenComparingLong(r -> -setDamageBonus(request, r.kit)).thenComparing(ties(request));
}

// Ties after the headline number: utility, cross-style damage, then the cheaper set.
static Comparator<Result> ties(Req request) {
    return comparingLong((Result r) -> -setUtility(request, r.kit))
        .thenComparingLong(r -> -setCrossStyleDamage(r.kit)).thenComparingInt(Result::getPurchaseCost);
}

// The first resultLimit results.
static List<Result> limit(List<Result> results, Req request) {
    return results.size() > request.resultLimit ? new ArrayList<>(results.subList(0, request.resultLimit)) : results;
}

// The candidate pools one optimize run searches: legal spells, the
// weapon pool, the non-weapon slot pools, and (lazily, per weapon) the
// compatible-ammo pools. Confined to the optimizer worker.
@AllArgsConstructor
public static class CandidatePools {
    List<Spell> spells;
    List<Gear> weapons;
    Map<Slot, List<Gear>> slotCandidates;
    final Map<Gear, List<Gear>> ammoByWeapon = new IdentityHashMap<>();
}

// Build the pools optimize(data, request) would build. Only useful with
// the pool-taking optimize overload, with an identical request.
public CandidatePools preparePools(Tables data, Req request) {
    Map<Slot, List<Gear>> slotCandidates = new EnumMap<>(Slot.class);
    for (Slot slot : SLOTS) {
        if (slot != AMMO) {
            // Ammo is weapon-scoped (see the top-N comment below) and
            // pooled lazily per weapon.
            slotCandidates.put(slot, candidates(data, request, slot, SLOT_LIMIT, null));
        }
    }
    return new CandidatePools( spellsFor(data, request), candidates(data, request, WEAPON, WEAPON_LIMIT, null), slotCandidates);
}

// optimize() over prebuilt pools - see preparePools for the contract.
public List<Result> optimize(Tables data, Req request, CandidatePools pools) {
    if (request.monster == null || request.style == null || request.getLevels() == null) return List.of();
    var spells = pools.spells;
    var weapons = pools.weapons;
    // No weapon: manual casting (Trying to fit in: no Vampyrium weapon is a
    // staff), or bare fists (The Fremennik Way).
    if (request.setRules != null && request.setRules.emptyHanded(request.style)) {
        weapons = new ArrayList<>(weapons);
        weapons.add(null);
    }
    var sc = new SpellContext(request, spells);

    List<Result> results = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    boolean dfs = shieldRequired(request);
    // Honesty rule (audit A3.2): with no protective shield in the pool the
    // constraint cannot be satisfied - half-applying it banned every 2h
    // weapon AND still returned an empty shield, while the neutral fill
    // could not restore pure-damage items (Ultor, Avernic). All-or-nothing
    // instead: fall back to the unconstrained hunt and FLAG the results,
    // so the panel says "assumes a super antifire" rather than quietly
    // recommending a worse set that protects nothing.
    boolean aa = false;
    if (dfs && keep(pools.slotCandidates.get(SHIELD), Dragonfire::wards).isEmpty()) {
        dfs = false;
        aa = true;
    }
    // Required slayer protection (field request 2026-08-08: "some
    // tasks where u need to equip something"): a mandated slot - mirror
    // shield vs a basilisk's gaze, a lit bug lantern to harm harpies at
    // all - enforces exactly like the dragonfire shield: the slot's pool
    // collapses to the acceptable items and non-complying weapon lines
    // die. Same all-or-nothing honesty rule: with no acceptable item in
    // the pool (unowned on the owned side), fall back to the
    // unconstrained hunt and let the mechanics note explain the gap. A
    // pin on the slot outranks - the player's explicit choice.
    Map<Slot, Set<Integer>> required = new EnumMap<>(Slot.class);
    for (var rule : RequiredGear.rulesFor(request.monster, request.waivers)) {
        var acceptable = rule.ids(data);
        if (request.pinnedFor(rule.slot) == null && !onlyIds(pools.slotCandidates.get(rule.slot), acceptable).isEmpty()) required.put(rule.slot, acceptable);
    }
    // The monster-side incoming constants for a defense-weighted beam,
    // hoisted once per optimize (call-scoped, worker-thread confined).
    Prepared incoming = request.defenseWeight > 0 ? Prepared.of(request) : null;
    Guard risk = Guard.of(data, request);
    Gear e2 = data.getGear(EFARITAY);
    boolean seedRing = tier(request.monster) == 2 && pools.slotCandidates.get(RING).contains(e2);
    // Void adds nothing until the helm, top, robe and gloves are all on,
    // so its partial lines fall below the cut in a stocked bank and the
    // full set is never priced (GitHub issue 18): every weapon line also
    // starts with the whole set on, and competes on its real numbers.
    var voidSeed = new EnumMap<Slot, Gear>(Slot.class);
    for (Slot slot : new Slot[]{HEAD, BODY, LEGS, HANDS}) {
        String word = slot != HEAD ? "void" : request.style == MELEE ? "void melee" : request.style == RANGED ? "void ranger" : "void mage";
        for (Gear item : pools.slotCandidates.get(slot)) if (item != null && item.norm.contains(word) && (!voidSeed.containsKey(slot) || item.norm.startsWith("elite"))) voidSeed.put(slot, item);
    }
    for (Gear weapon : weapons) {
        // Dragonfire without a potion: the shield slot is spoken for,
        // so two-handed weapons cannot provide protection.
        if (dfs && weapon != null && weapon.twoh) continue;
        // Same for a required protective shield (basilisk gaze, the
        // harpies' lantern): a two-hander cannot comply.
        if (required.containsKey(SHIELD) && weapon != null && weapon.twoh) continue;
        // The ammo top-N must be cut AFTER weapon compatibility: bolts
        // and javelins out-score every arrow on raw ranged strength, so
        // a global cut starves arrow weapons of usable ammo entirely.
        List<Gear> ammoCandidates = pools.ammoByWeapon.computeIfAbsent(weapon, w -> candidates(data, request, AMMO, SLOT_LIMIT, w));
        List<SearchState> states = new ArrayList<>();
        var bg = new EnumMap<Slot, Gear>(Slot.class);
        bg.put(WEAPON, weapon);
        states.add(new SearchState(bg, budgetCost(request, weapon)));
        if (seedRing) {
            // vs tier 2 the line also starts with the ring on: an immune
            // partial set dies before the ring slot (ISS-01M5RM2A7FFR9XWKATPX877TDD)
            var ringed = new EnumMap<Slot, Gear>(bg);
            ringed.put(RING, e2);
            states.add(new SearchState(ringed, budgetCost(request, weapon) + budgetCost(request, e2)));
        }
        if (voidSeed.size() == 4) {
            // Each piece's cost lands when its slot comes up.
            var seeded = new EnumMap<Slot, Gear>(bg);
            seeded.putAll(voidSeed);
            states.add(new SearchState(seeded, budgetCost(request, weapon)));
        }

        // Set rules (ISS-01M5XA7NVZYGVR3EVTM05XHXKP): each slot still to fill
        // bounds what it can add, so a partial set dies only when no choice
        // left could meet a rule; the last slot's bound is 0 - exact.
        var bounds = request.setRules == null || request.setRules.rules.isEmpty() ? null
            : new RuleBounds(request.setRules, pools, ammoCandidates, weapon);
        // Beam trials never reach the panel - skip the counted-bonus
        // bookkeeping until the final rescore below.
        calculator.setCollectCounted(false);
        int slotIndex = -1;
        for (Slot slot : SLOTS) {
            slotIndex++;
            List<SearchState> next = new ArrayList<>();
            var candidates = candidatesForSlotWithWeapon(
                slot == AMMO ? ammoCandidates : pools.slotCandidates.get(slot), weapon, slot);
            if (dfs && slot == SHIELD) {
                // Dragonfire gear mode: the shield MUST protect (no empty slot).
                candidates = keep(candidates, Dragonfire::wards);
                if (candidates.isEmpty()) break; // no owned protection - this weapon line dies
            }
            if (required.containsKey(slot)) {
                candidates = onlyIds(candidates, required.get(slot));
                if (candidates.isEmpty()) break; // cannot comply on this line - it dies
            }
            for (var state : states) {
                Gear held = state.gear.get(slot);
                for (Gear item : candidates) {
                    // A seeded line keeps the piece it started with.
                    if (held != null && item != held) continue;
                    // Saturating: a "max" budget plus a full endgame set
                    // can push an int sum past overflow.
                    int cost = (int) min((long) state.cost + budgetCost(request, item), Integer.MAX_VALUE);
                    if (!withinBudget(request, cost)) continue;
                    var gear = new EnumMap<Slot, Gear>(state.gear);
                    if (item != null) gear.put(slot, item);
                    Kit kit = Kit.adopting(gear);
                    if (bounds != null && !bounds.reachable(kit, slotIndex + 1)) continue;
                    // Wilderness risk budget: the kept 3-4 are immune;
                    // everything else may drop, and its TOTAL value must
                    // stay within budget. Monotone (adding items never
                    // lowers risk), so pruning partial states is safe.
                    long riskGp = 0;
                    long potentialRiskGp = 0;
                    if (risk != null) {
                        riskGp = riskGp(kit, null, risk.kept);
                        potentialRiskGp = riskGp(kit, null, 0);
                        if (riskGp > risk.capGp || risk.unprotected(kit, null)) continue;
                    }
                    Result score = bsr(request, kit, sc);
                    if (score == null) continue;
                    // Tiny attack-roll nudge: vs guaranteed-hit monsters
                    // (tormented demons) accuracy gear ties on DPS, and a
                    // pure cost tie-break picked snakeskin boots over
                    // pegasians. Never outweighs a real DPS difference.
                    next.add(new SearchState(gear, cost, beamScore(request, score, kit, incoming), riskGp, potentialRiskGp));
                }
            }
            // On DPS ties prefer less risk (an untradeable that crumbles
            // on death must lose to a glory that rides a kept slot),
            // then lower purchase cost. Deliberately NO utility tie-break
            // HERE: reordering the beam cut changes which partials survive
            // pruning (tried - it broke "lifting the dragonfire constraint
            // never costs dps"). Utility decides at the RESULTS sort only.
            next.sort(comparingDouble(SearchState::getScore).reversed()
                .thenComparingLong(SearchState::getRiskGp) .thenComparingInt(SearchState::getCost));
            states = cutBeam(next, request.risky());
            // A named item usually costs dps, so its lines fall below the
            // cut: the best 8 at each count of named items worn stay on (next
            // is score-sorted). With no rule naming items every line counts
            // 0, so nothing past the cut stays; % only guards the array.
            if (request.setRules != null) {
                var levels = new int[99];
                for (int i = 0; i < next.size(); i++) if (levels[request.setRules.namedProgress(Kit.adopting(next.get(i).gear)) % 99]++ < 8 && i >= BEAM_WIDTH) states.add(next.get(i));
            }
            if (states.isEmpty()) break;
        }

        // Rescore the survivors WITH counted bonuses - these are the
        // results the panel can show.
        calculator.setCollectCounted(true);
        for (var state : states) {
            Kit kit = Kit.adopting(state.gear);
            if (request.setRules != null && !request.setRules.holds(kit)) continue;
            String signature = signature(kit);
            if (!seen.add(signature)) continue;
            Result scored = bsr(request, kit, sc);
            if (scored != null) results.add(scored.withPurchaseCost(state.cost));
        }
    }

    Map<Result, Long> rbr = new IdentityHashMap<>();
    if (request.risky()) for (Result result : results) rbr.put(result, riskGp(result.kit, null, request.maxTr));
    // A defense-weighted run ranks its results by the same weighted
    // score the beam used; a pure run keeps the plain dps order.
    Map<Result, Double> weighted = new IdentityHashMap<>();
    if (incoming != null) for (Result result : results) weighted.put(result, beamScore(request, result, result.kit, incoming));
    results.sort(ranking(request, weighted, rbr));
    if (aa) results.replaceAll(r -> r.withAntifireAssumed(true));
    return limit(results, request);
}

// Per-optimize spell scratch: the withSpell request per spell (they do
// not vary per candidate set) and, per weapon, which spells are legal -
// spell legality depends only on the weapon and the monster, and the
// beam re-asks it for thousands of armour combinations around the same
// weapon. Created and confined per optimize/fill call (the worker
// thread), never stored on the optimizer.
static class SpellContext {
    List<Spell> spells;
    Req[] spellRequests;
    Map<Gear, boolean[]> allowedByWeapon = new IdentityHashMap<>();

    SpellContext(Req request, List<Spell> spells) {
        this.spells = spells;
        boolean magic = request.style == MAGIC && request.isAutoSpell();
        spellRequests = new Req[magic ? spells.size() : 0];
        for (int i = 0; i < spellRequests.length; i++) spellRequests[i] = request.withSpell(spells.get(i));
    }

    boolean[] allowedFor(Req request, Kit kit) {
        Gear weapon = kit.weapon();
        var allowed = allowedByWeapon.get(weapon);
        if (allowed == null) {
            allowed = new boolean[spells.size()];
            for (int i = 0; i < allowed.length; i++) allowed[i] = spellAllowed(request, kit, spells.get(i));
            allowedByWeapon.put(weapon, allowed);
        }
        return allowed;
    }
}

// Spell contexts by request, for bestSpellFor's repeat callers.
Map<Req, SpellContext> spellContexts = Collections.synchronizedMap(new WeakHashMap<>());

// A set's DPS with the best autocast an auto-spell magic request may
// cast - the pick optimize() makes - on the caller's calculator. A group
// scored its shared sets with no spell, so a staff that needs an
// autocast lost to a powered staff (ISS-01M5K9KFJH7EZ0GMAKNGZ4K2JG,
// Andrew 2026-10-22: the trident beat his smoke staves at Barrows).
public Result bestSpellFor(Tables data, Req request, Kit kit, Calc calc) {
    if (kit == null) return null;
    if (powered(kit.weapon())) return calc.calculate(request, kit);
    SpellContext context = spellContexts.computeIfAbsent(request, r -> new SpellContext(r, spellsFor(data, r)));
    boolean[] allowed;
    synchronized (context) { allowed = context.allowedFor(request, kit); }
    Result best = null;
    for (int i = 0; i < allowed.length; i++) if (allowed[i]) best = Result.better(best, calc.calculate(context.spellRequests[i], kit));
    return best;
}

// The equipped ids as a set to score, or null when nothing known is
// worn. Ammunition a worn Dizana's quiver holds rides with the set when
// the weapon can fire it: the quiver sits outside the equipment slots
// (field report 2026-12-03).
public static Kit worn(Tables data, Collection<Integer> on, Collection<Integer> quiver) {
    Map<Slot, Gear> gear = new EnumMap<>(Slot.class);
    for (int id : on) {
        Gear item = data.getGear(id);
        if (item != null) gear.put(item.slot, item);
    }
    if (gear.isEmpty()) return null;
    Kit kit = new Kit(gear);
    if (QuiverAmmo.wearsQuiver(kit)) for (int id : quiver) {
        Gear held = data.getGear(id);
        if (strengthApplies(held, kit.weapon())) kit.quiverAmmo = held;
    }
    return kit;
}

// One given set scored under the request - the Worn card: your
// equipped gear at the Yours side's own prayers, boosts and mob.
public Result wear(Tables data, Req request, Kit kit) {
    // No card for a style the worn weapon cannot attack in (unarmed is melee).
    Gear weapon = kit.weapon();
    if (weapon == null ? request.style != MELEE : !weapon.isWeaponFor(request.style)) return null;
    return bsr(request, kit, new SpellContext(request, spellsFor(data, request)));
}

Result bsr(Req request, Kit kit, SpellContext context) {
    if (request.style != MAGIC || !request.isAutoSpell()) {
        // A pinned spell rides only weapons that can autocast it - the
        // same legality the auto path enforces. Without this a powered
        // staff priced its own built-in and outbid the legal staves
        // (field report 2026-08-09: Blood Barrage pin, Trident answer).
        if (request.style == MAGIC && request.spell != null && !spellAllowed(request, kit, request.spell)) {
            // A PINNED powered staff is the stronger intent: it casts
            // its built-in (field report 2026-09-06: the sceptre pin
            // vanished under a pinned spell).
            if (!powered(kit.weapon()) || !request.isPinned(kit.weapon().id)) return null;
        }
        return calculator.calculate(request, kit);
    }
    Result best = null;
    boolean ps = powered(kit.weapon());
    if (ps) best = Result.better(best, calculator.calculate(request, kit));
    if (!ps) {
        var allowed = context.allowedFor(request, kit);
        for (int i = 0; i < allowed.length; i++) if (allowed[i]) best = Result.better(best, calculator.calculate(context.spellRequests[i], kit));
    }
    // No legal spell for this staff/book: no result - a spell-less
    // 'cast' has max hit 0 and produced garbage 0.04-dps rows.
    return best;
}

static List<Spell> spellsFor(Tables data, Req request) {
    var all = spellsForUnfiltered(data, request);
    // Yours-side honesty (field report 2026-08-27): never autocast a
    // spell whose blood/soul/death/wrath runes the bank does not hold.
    // Runs before the mob whitelists so a nibbler/Salarin lock cannot
    // resurrect a spell the player cannot pay for. The ceiling and the
    // upgrade-budget mode keep every spell - one prices the game, the
    // other already assumes purchases.
    if (request.candidateMode == OWNED_ONLY) all = keep(all, spell -> SpellRunes .premiumRunesOwned(spell.name, request.oi));
    // An excluded rune rules out its spells in every mode (field report
    // 2026-12-16: blood runes excluded, a Wave still the pick).
    all = keep(all, spell -> SpellRunes.runesAllowed(spell.name, request.excludedItems));
    // Nibblers: locked to the barrages (field decision 2026-08-06) -
    // Ice clears the trio, Blood heals off it; any other autocast is
    // the wrong advice for the mob whose role is being barraged.
    if (isNibbler(request.monster)) return keep(all, spell -> "Ice Barrage".equals(spell.name) || "Blood Barrage".equals(spell.name));
    // Salarin: strike casts are the ONLY damage (the same whitelist
    // isImmune enforces), and the elemental prune would drop them as
    // dominated - short-circuit past it.
    if (isSalarin(request.monster)) return keep(all, Mechanics::salarinDamagingSpell);
    if (!request.spellbookLock.isEmpty()) all = keep(all, spell -> request.spellbookLock.equalsIgnoreCase(spell.spellbook));
    // A task's spell family (You're a wizard: earth spells only).
    if (request.setRules != null) all = keep(all, spell -> request.setRules.allowsSpell(Names.lower(spell.name)));
    return pruneDominatedElementals(all, request);
}

// The elements passing one predicate - the shape every pool filter
// shares. Runs per optimize or per weapon line, never in the beam.
static <T> List<T> keep(List<T> all, Predicate<T> filter) {
    List<T> kept = new ArrayList<>(all.size());
    for (T element : all) if (filter.test(element)) kept.add(element);
    return kept;
}

// Plain elementals are interchangeable up to (effective max hit at this
// magic level, weakness match): the DPS chain reads nothing else from
// them, so for any loadout two same-class spells score identically and
// only the FIRST in list order can win (better() keeps the first on
// ties). Keeping one spell per class cuts the beam's per-trial spell
// loop from ~20 calculates to ~2 without changing any result. Spells
// with their own rules (Magic Dart, god/Iban casts, demonbane,
// ancients) are never pruned.
static List<Spell> pruneDominatedElementals(List<Spell> spells, Req request) {
    if (spells.isEmpty() || request.monster == null) return spells;
    String weakness = request.monster.weaknessElement;
    int mag = request.getLevels().magic;
    List<Spell> kept = new ArrayList<>(spells.size());
    // Dominance is per (weakness-match, twinflame-doubling) CELL, not
    // per class alone: the staff's 40% second hit applies to
    // Bolt/Blast/Wave but NOT Strike/Surge, so a lower-max Wave can
    // out-dps the Surge that "dominates" it whenever a twinflame is in
    // the pool. Field bug 2026-08-06: Wind Surge (24) pruned Wind Wave
    // (20) before evaluation, and a pinned twinflame staff was told to
    // autocast the worse spell. The prune runs request-level - it
    // cannot see the weapon - so both tier-groups survive to the
    // per-loadout evaluation, which prices the second hit correctly.
    // An amulet of air/water/earth/fire in the pool lifts one element
    // only: keep a cell per element then.
    boolean pe = elementAmuletInPool(request);
    var best = new int[pe ? 16 : 4];
    Arrays.fill(best, -1);
    for (Spell spell : spells) {
        if (!isPlainElemental(spell)) {
            kept.add(spell);
            continue;
        }
        boolean match = spell.element.equals(weakness);
        int cell = (match ? 2 : 0) + (twinflameDoubles(spell) ? 1 : 0)
            + (pe ? 4 * ELEMENTS.indexOf(spell.element) : 0);
        int effective = elementalSpellMax(spell, mag);
        if (effective > best[cell]) {
            kept.add(spell);
            best[cell] = effective;
        }
    }
    return kept;
}

static List<String> ELEMENTS = List.of("air", "water", "earth", "fire");
// Amulet of air, water, earth, fire (gameval ids).
static int[] ELEMENT_AMULETS = {34407, 34413, 34419, 34425};

static boolean elementAmuletInPool(Req request) {
    return request.candidateMode != OWNED_ONLY || Arrays.stream(ELEMENT_AMULETS).anyMatch(request.oi::owns);
}

static List<Spell> spellsForUnfiltered(Tables data, Req request) {
    if (request.style != MAGIC || !request.isAutoSpell()) return List.of();
    List<Spell> spells = new ArrayList<>();
    for (Spell spell : data.spells) if (request.getLevels().magic >= spell.mag) spells.add(spell);
    spells.sort(comparingInt(Spell::getMaxHit).reversed());
    return spells.isEmpty() ? data.spells : spells;
}

List<Result> optimizeAny(Tables data, Req request) {
    List<Result> merged = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (Style style : concreteValues()) {
        Req styled = request.withStyle(style);
        for (Result result : optimize(data, styled)) {
            String signature = result.attackType + ":" + signature(result.kit);
            if (seen.add(signature)) merged.add(result);
        }
    }
    merged.sort(comparingDouble(Result::getDps).reversed().thenComparing(ties(request)));
    return limit(merged, request);
}

List<Gear> candidates(Tables data, Req request, Slot slot, int limit, Gear fw) {
    // A pinned slot has exactly one candidate: the player's explicit
    // choice (bracelet of slaughter class - value the model cannot
    // price) bypasses exclusions, mode, scoring, and dedupe; the
    // optimizer's job becomes building the best set AROUND it. Pinned
    // ammo still respects weapon compatibility - an incompatible
    // weapon line dies honestly instead of computing nonsense.
    Integer pi = request.pinnedFor(slot);
    Gear pinned = pi == null ? null : data.getGear(pi);
    if (pinned != null) return new ArrayList<>(slot == AMMO && fw != null && !compatible(pinned, fw) ? List.of() : List.of(pinned));
    // Dragonfire gear mode: protective shields must reach the pool even
    // though most have zero offensive stats (the score filter and the
    // stat-dedupe would silently drop the anti-dragon shield).
    boolean needProtectiveShield = slot == SHIELD && shieldRequired(request);
    // Required slayer protection rides the same rescue: a mirror shield
    // or earmuffs would die at the score cut, and the beam's enforcement
    // needs them present in the pool.
    var rk = request.pinnedFor(slot) == null
        ? RequiredGear.requiredIds(request.monster, data, request.waivers).get(slot) : null;
    boolean atl = slot != WEAPON && atlatlInPlay(data, request);
    // Vampyres (ISS-01M5RM2A7FFR9XWKATPX877TDD): Efaritay's aid has no
    // stats, so it rides past the score cut; vs tier 2 so does a
    // vampyrebane weapon (the sunspear hits uncapped there; silver ones
    // cap at 10, and every other weapon needs the ring, which the beam
    // seeds - immune lines just score nothing).
    int tier = tier(request.monster);
    List<Gear> protectives = new ArrayList<>();
    List<Gear> rows = new ArrayList<>();
    // Rules that name items (ISS-01M67DW3T4FRYM42ENDM6HAXGG, Andrew 2026-10-30:
    // "LL: find a set when a rule names items the score cut drops"): an item
    // can count toward "two Hueycoatl pieces worn" and score nothing for the
    // style, and with none in any pool RuleBounds kills every line at once.
    // Weapons stay out: a weapon line costs a whole beam, armour can carry these.
    Rules sr = slot == WEAPON ? null : request.setRules;
    List<Gear> allowed = new ArrayList<>();
    for (Gear item : data.items(slot)) {
        if (slot == AMMO && fw != null && !compatible(item, fw)) continue;
        // Ornament/locked/degraded variants: identical stats to the base
        // item, so suggesting them is noise - the base stands in, and
        // canonicalized ownership credits owned variants to it.
        if (!eligible(data, request, item)) continue;
        // An uncharged/broken/locked WEAPON is a variant of its charged
        // twin since ISS-01M5QQV2TGQ5X730T0JJ75S1RD (eligible() drops it,
        // ownership credits the twin). Armour keeps the dedupe tie-break
        // instead: an inactive crystal piece is still legitimately
        // wearable. The weapon bars must come BEFORE the top-N cut: vyre
        // weapons and halberds never win generic rough-score ranking, but
        // vs tier-3 vampyres / flying monsters they are the only weapons
        // that can deal damage at all.
        if (slot == WEAPON && (!item.isWeaponFor(request.style) || !weaponUsable(request.monster, request.style, item)
            || !weaponCanEverWork(request.monster, request.style, item))) {
            continue;
        }
        boolean hurts = tier == 2 && slot == WEAPON && bane(2, request.style, item);
        // A charged tome scores like an empty shield (0% damage) and the
        // three share one stat key, so without this rescue the pool keeps
        // at most one and the spell-matched one is luck (field report
        // 2026-10-18: the tome of water lost to the ward).
        boolean protective = needProtectiveShield && wards(item) || slot == SHIELD && request.style == MAGIC
                && item.norm.startsWith("tome of ") && "charged".equals(item.ver)
            || hurts || slot == RING && tier > 0 && item.id == EFARITAY || keepInPool(request.monster, item);
        boolean ri = rk != null && rk.contains(item.id);
        // Defense-weighted runs must SEE pure-defence gear - ring of
        // suffering, guardian boots, tank shields score zero offence and
        // would never enter the pool otherwise.
        boolean defensiveCandidate = request.defenseWeight > 0 && slot != WEAPON && utilityScore(request, item) > 0;
        // A weapon's own paired ammo never dies at the score cut: atlatl
        // darts carry no stats, and without them the atlatl's line had no
        // ammo and never scored a set (ISS-01M5PTESXPE03VZP9JB8X93KRF).
        boolean pairedAmmo = slot == AMMO && fw != null && strengthApplies(item, fw);
        if (sr != null && allowedByMode(request, item)) allowed.add(item);
        if (slot != WEAPON && !protective && !ri && !defensiveCandidate && !pairedAmmo
            && candidateScore(request, item, atl) <= 0) {
            continue;
        }
        if (!allowedByMode(request, item)) continue;
        if (protective || ri) {
            protectives.add(item);
            continue;
        }
        rows.add(item);
    }

    var byScore = comparingDouble((Gear item) -> candidateScore(request, item, atl)).reversed().thenComparingInt(Gear::cost);
    rows.sort(byScore);
    rows = dedupe(rows, request);
    if (rows.size() > limit) {
        List<Gear> cut = new ArrayList<>(rows.subList(0, limit));
        // Your own weapons and your sims never fall off the weapon cut:
        // the rough stat score misses rule-based worth (a smoke staff's
        // +10% on standard spells), and the swaps strip prices every
        // eligible item - an owned weapon it rates above the worn one
        // must be a weapon the search saw (ISS-01M5PHE6WD81W8542RW71EXSHC).
        if (slot == WEAPON) for (Gear item : rows.subList(limit, rows.size())) if (request.oi.owns(item.id) || request.isDream(item.id)) cut.add(item);
        // Defense-weighted runs keep a second tier: the best defensive
        // items by utility beyond the offensive cut, so the beam can
        // genuinely trade damage for safety.
        if (request.defenseWeight > 0 && slot != WEAPON) {
            List<Gear> defensive = new ArrayList<>(rows.subList(limit, rows.size()));
            defensive.sort(comparingLong((Gear item) -> utilityScore(request, item)).reversed());
            for (Gear item : defensive.subList(0, min(8, defensive.size()))) if (utilityScore(request, item) > 0) cut.add(item);
        }
        rows = cut;
    }
    rows.addAll(protectives);
    // Each rule's own 3 best, so one rule cannot crowd out another.
    if (sr != null) for (Rules.Rule r : sr.rules) if (r.names()) allowed.stream().filter(i -> Rules.of(i, r.getStat()) > 0).sorted(byScore).limit(3).filter(Predicate.not(rows::contains)).forEach(rows::add);
    if (slot != WEAPON) rows.add(0, null);
    return rows;
}

// Beam cut. Risk-capped hunts swap the tail of the score cut for the
// lowest-risk survivors: risk grows monotonically as slots fill, so a
// beam of pure score-leaders can march everyone past the cap and die
// even though a cheap compliant set exists. The reserve guarantees a
// low-risk line reaches the last slot. Ties keep score order (next is
// score-sorted and the sort is stable).
static List<SearchState> cutBeam(List<SearchState> next, boolean riskConstrained) {
    if (next.size() <= BEAM_WIDTH) return next;
    if (!riskConstrained) return new ArrayList<>(next.subList(0, BEAM_WIDTH));
    // The reserve rides ON TOP of the score cut (96 + 8) rather than
    // displacing its tail: swapping out ranks 89-96 measurably cost
    // dps on lines whose winner grew from a mid-rank seed.
    List<SearchState> kept = new ArrayList<>(next.subList(0, BEAM_WIDTH));
    List<SearchState> rest = new ArrayList<>(next.subList(BEAM_WIDTH, next.size()));
    // Reserve by TOTAL droppable value, not current unprotected risk:
    // early partials all tie at riskGp 0 (everything worn so far rides
    // the kept slots), and a riskGp sort re-kept the score leaders -
    // the genuinely cheap line still starved (field follow-up
    // 2026-07-18: KBD magic offered ancient staff while the compliant
    // dragon hunter wand + cheap-robes line was beam-pruned).
    rest.sort(comparingLong(SearchState::getPotentialRiskGp));
    kept.addAll(rest.subList(0, min(RISK_RESERVE, rest.size())));
    return kept;
}

// The candidates whose ids are acceptable for a required slot -
// nulls drop too, a mandated slot may not ride empty.
static List<Gear> onlyIds(List<Gear> candidates, Set<Integer> ids) {
    return keep(candidates, item -> item != null && ids.contains(item.id));
}

static List<Gear> candidatesForSlotWithWeapon(List<Gear> candidates, Gear weapon, Slot slot) {
    if (slot == SHIELD && weapon != null && weapon.twoh) return Collections.singletonList(null);
    if (slot != AMMO) return candidates;
    List<Gear> result = keep(candidates, item -> compatible(item, weapon));
    if (result.isEmpty() && compatible(null, weapon)) return Collections.singletonList(null);
    return result;
}

static final int ECLIPSE_ATLATL = 29000;

// The eclipse atlatl can be this ranged request's weapon: eligible and
// allowed by the candidate mode (owned, simmed, or the whole game).
static boolean atlatlInPlay(Tables data, Req request) {
    Gear atl = request.style == RANGED ? data.getGear(ECLIPSE_ATLATL) : null;
    return atl != null && eligible(data, request, atl) && allowedByMode(request, atl);
}

// atlatl: the eclipse atlatl is in play, so a slot's gear also scores
// by what the atlatl hits with - ranged accuracy and MELEE strength -
// and the better of the two scores keeps either kind in the pool
// (ISS-01M5PTESXPE03VZP9JB8X93KRF, field report 2026-10-23: "atlatl gets its
// damage from melee strength but does range damage ... the calc might
// be trying to match it with range boosting gear": ferocious gloves,
// ultor, torture and primordials never entered the ranged pools).
static double candidateScore(Req request, Gear item, boolean atl) {
    boolean pray = request.praying();
    double score = item.roughScore(request.style, pray);
    if (atl) {
        score = max(score, item.offensive.ranged + item.bonuses.strength * 2.5
            + (pray ? max(0, item.bonuses.prayer) * 0.25 : 0));
    }
    if (slayerTaskHeadCandidate(request, item)) score += 10_000.0;
    String name = label(item);
    if (request.style == MAGIC) {
        // Flat spell adds live in the DPS model, not the raw stats: the
        // gauntlets score zero here and the element amulets tie a crowd
        // of glories, so the pool cut dropped them (field report
        // 2026-09-08: simmed chaos gauntlets lost to the bracelet).
        Spell spell = request.spell;
        if (name.contains("chaos gauntlets") && (spell == null || "Bolt".equals(spell.word2))) score += 2_000.0;
        String element = spell == null ? "" : spell.element;
        if (name.equals("elemental amulet") && (spell == null || !element.isEmpty())
            || name.startsWith("amulet of ") && (spell == null ? ELEMENTS.contains(name.substring(10)) : name.equals("amulet of " + element))) {
            score += 2_000.0;
        }
    }
    if (request.monster != null) {
        if (request.monster.is("undead") && name.contains("salve amulet")) {
            // Tiered: the salve family stat-ties at zero raw stats, so
            // dedupe keeps the first of equals - score the stronger
            // enchant/imbue higher so the survivor is the variant the
            // DPS chains actually reward ((ei) > (i)/(e) > base). Field-
            // found: the BASE salve was shadowing the (ei) in game-best
            // pools, so ranged/magic "salve" suggestions did nothing.
            score += name.contains("(ei)") ? 5_300.0 : name.contains("(i)") || name.contains("salve amulet (e)") ? 5_150.0 : 5_000.0;
        }
        if (item.demonbane && request.monster.is("demon")) score += 4_000.0;
        // One-shot demonbane vs the Sire's vents lives entirely in the
        // DPS model - raw stats rank the Scorching bow under a blowpipe,
        // so without a boost the weapon cut prunes the actual answer
        // (pool lesson; field report 2026-08-05). Flag first: this runs
        // inside the pool sort's comparator.
        if (item.demonbane && isRespiratorySystem(request.monster)) score += 10_000.0;
    }
    // Set pieces whose value lives in the DPS model, not raw stats
    // (shortlist_boosts.json): each block lifts a piece once.
    // Wilderness/revenant conditionals ride the same table: their +50%
    // passive and the incoming-nullify live in the DPS models, and so do
    // the monster-attribute rows (dragon hunter, keris, the leaf-bladed
    // battleaxe, golembane, Verac's at a prayer-immune phase - see the
    // table's notes), keyed "attr:<attribute>".
    boolean usable = !badVersion(item);
    List<String> keys = new ArrayList<>(List.of("all", request.style.name(),
        usable && request.wild ? "wilderness" : "", usable && isRevenant(request) ? "revenant" : ""));
    if (request.monster != null) for (String attribute : request.monster.attributesLower) keys.add("attr:" + attribute);
    for (String key : keys) {
        for (Map<String, Integer> block : SHORTLIST_BOOSTS.getOrDefault(key, List.of())) {
            for (var e : block.entrySet()) {
                if (name.contains(e.getKey())) {
                    score += e.getValue();
                    break;
                }
            }
        }
    }
    return score;
}

// Risk the pinned items alone carry - the wilderness cap constrains
// the REST of the set, never the player's explicit picks. Cheap when
// nothing is pinned (the overwhelmingly common case).
static long pinnedRiskFloor(Tables data, Req request) {
    if (request.pinnedItems.isEmpty()) return 0;
    var gear = new EnumMap<Slot, Gear>(Slot.class);
    for (var entry : request.pinnedItems.entrySet()) {
        Gear item = data.getGear(entry.getValue());
        if (item != null) gear.put(entry.getKey(), item);
    }
    return gear.isEmpty() ? 0 : riskGp(Kit.adopting(gear), null, request.maxTr);
}

static Set<Integer> pinnedIds(Req request) {
    return request.pinnedItems.isEmpty() ? Set.of() : new HashSet<>(request.pinnedItems.values());
}

// Per rule, the least and most the slots from index k on can still add
// (each slot's pool, the empty slot counting 0) - suffix sums.
class RuleBounds {
    List<Rules.Rule> rules;
    double[][] lo, hi;

    RuleBounds(Rules setRules, CandidatePools pools, List<Gear> ammo, Gear weapon) {
        rules = setRules.rules;
        int n = SLOTS.length;
        lo = new double[rules.size()][n + 1];
        hi = new double[rules.size()][n + 1];
        for (int k = n - 1; k >= 0; k--) {
            Slot slot = SLOTS[k];
            List<Gear> pool = candidatesForSlotWithWeapon(slot == AMMO ? ammo : pools.slotCandidates.get(slot), weapon, slot);
            for (int r = 0; r < rules.size(); r++) {
                double min = 0, max = 0;
                for (Gear item : pool) {
                    double v = Rules.of(item, rules.get(r).getStat());
                    min = min(min, v);
                    max = max(max, v);
                }
                lo[r][k] = lo[r][k + 1] + min;
                hi[r][k] = hi[r][k + 1] + max;
            }
        }
    }

    // Could the slots from index k on still bring every rule home?
    boolean reachable(Kit kit, int k) {
        for (int r = 0; r < rules.size(); r++) {
            double total = Rules.total(kit, rules.get(r).getStat());
            if (!rules.get(r).reachable(total + lo[r][k], total + hi[r][k])) return false;
        }
        return true;
    }
}

// The request-level risk constants of a wilderness hunt, hoisted out of
// the trial loops (they were rebuilt - floor Kit + a HashSet - per
// candidate): the kept slots, the cap (the budget raised by the pinned
// items' own risk floor, since the cap constrains the REST of the set),
// the pinned ids and the protect-only ids. Null off the Wilderness.
public static class Guard {
    int kept;
    long capGp;
    Set<Integer> pinned;
    Set<Integer> protectOnly;

    Guard(Tables data, Req request) {
        kept = request.maxTr;
        capGp = request.riskBudgetGp + pinnedRiskFloor(data, request);
        pinned = pinnedIds(request);
        protectOnly = request.protectOnlyItems;
    }

    public static Guard of(Tables data, Req request) {
        return request.risky() ? new Guard(data, request) : null;
    }

    // The set (plus a carried spec weapon) would drop more than the cap.
    boolean exceedsCap(Kit kit, Gear spec) { return riskGp(kit, spec, kept) > capGp; }

    // An item the player flagged "only bring if protected" may never
    // ride UNPROTECTED in a low-risk set, no matter the cap - unless
    // they PINNED it.
    boolean unprotected(Kit kit, Gear spec) {
        return risksUnprotected(kit, spec, kept, pinned, protectOnly);
    }

    public boolean vetoes(Kit kit, Gear spec) {
        return exceedsCap(kit, spec) || unprotected(kit, spec);
    }
}

static boolean isRevenant(Req request) {
    return request.monster != null && request.monster.isRevenant();
}

static boolean slayerTaskHeadCandidate(Req request, Gear item) {
    if (!request.onTask || request.monster == null || !request.monster.slayerMonster || item == null || !item.isSlayerHead()) return false;
    return request.style == MELEE || item.imbuedHead();
}

// Style -> blocks of name -> shortlist boost (shortlist_boosts.json).
static Map<String, List<Map<String, Integer>>> SHORTLIST_BOOSTS = new HashMap<>();

static {
    table("shortlist_boosts.json", new TypeToken<List<Map<String, Integer>>>() { }.getType(), SHORTLIST_BOOSTS);
}

// A resource of name -> table, its underscore keys (comments) skipped.
public static <T> void table(String resource, Type type, Map<String, T> into) {
    Map<String, JsonElement> root = Json.read(resource, new TypeToken<Map<String, JsonElement>>() { }.getType());
    root.forEach((key, value) -> {
        if (!key.startsWith("_")) into.put(key, Json.gson().fromJson(value, type));
    });
}

// Spell -> the weapons that cast it (spell_staves.json).
static Map<String, List<String>> SPELL_STAVES = new HashMap<>();

static {
    table("spell_staves.json", new TypeToken<List<String>>() { }.getType(), SPELL_STAVES);
}

static boolean spellAllowed(Req request, Kit kit, Spell spell) {
    String sn = spell.name;
    String weapon = label(kit.weapon());
    if (powered(kit.weapon())) return false;
    if (sn.contains("Demonbane") && (request.monster == null || !request.monster.is("demon"))) return false;
    if ("Crumble Undead".equals(sn) && (request.monster == null || !request.monster.is("undead"))) return false;
    // A book's own list (ancient, arceuus) before a spell's.
    var staves = SPELL_STAVES.getOrDefault(spell.spellbook, SPELL_STAVES.get(sn));
    return staves == null || !weapon.contains("harmonised") && staves.stream().anyMatch(weapon::contains);
}

static String label(Gear item) { return item == null ? "" : item.labelLower(); }

static boolean powered(Gear weapon) { return Calc.powered(weapon); }

static boolean allowedByMode(Req request, Gear item) {
    // THE GAUNTLET (field spec 2026-07-18): fights inside are locked
    // to the raid-crafted tiers - mainland gear never enters, and
    // ownership is irrelevant because everything is made in the run.
    String g = GauntletRules.family(request.monster);
    if (g != null) return GauntletRules.allowed(g, item);
    boolean owned = request.oi.owns(item.id) || request.isDream(item.id);
    var mode = request.candidateMode;
    if (!item.tradeable) {
        // ALL_STANDARD means "everything obtainable in the game" - untradeables
        // (fire cape, void, barrows gloves...) count without being owned.
        // Every other mode is ownership/budget-scoped, and untradeables can't
        // be bought, so there they require ownership.
        // Exception: quest rewards (mostly untradeable) can be earned, so the
        // upgrade budget - the "show me obtainable gear" switch - admits them.
        return request.includeUntradeables && (mode == ALL_STANDARD || owned
                || (mode == OWNED_OR_BUDGET && QuestRewardItems.isQuestReward(item)));
    }
    // A tradeable with no price is unaffordable in the budget modes.
    boolean affordable = item.estimate != null && item.cost() <= request.budget;
    switch (mode) {
        case ALL_STANDARD:
            return item.estimate != null || owned;
        case OWNED_ONLY:
            return owned;
        case OWNED_OR_BUDGET:
            // The upgrade budget is the "show me obtainable gear" switch:
            // quest rewards are obtainable too - for effort, not coins.
            return owned || affordable || QuestRewardItems.isQuestReward(item);
        case BUDGET:
        default:
            return affordable;
    }
}

static int budgetCost(Req request, Gear item) {
    // Dream items are pretend-owned: free against the upgrade budget
    // (the panel prices the dream separately). Quest rewards are free
    // too when the budget admitted them - they cost effort, not gp
    // (the panel labels them with their source quest instead).
    if (item == null || request.oi.owns(item.id) || request.isDream(item.id)
        || request.isPinned(item.id) || (request.candidateMode == OWNED_OR_BUDGET && QuestRewardItems.isQuestReward(item))) {
        return 0;
    }
    return item.cost();
}

static boolean withinBudget(Req request, int cost) {
    return request.candidateMode == ALL_STANDARD || cost <= request.budget;
}

static List<Gear> dedupe(List<Gear> rows, Req request) {
    Map<StatKey, Gear> best = new LinkedHashMap<>();
    for (Gear item : rows) {
        var key = new StatKey(item);
        Gear current = best.get(key);
        if (current == null || betterEquivalent(request, item, current)) best.put(key, item);
    }
    return new ArrayList<>(best.values());
}

// The stat-identity of a gear item for dedupe(): two items with equal
// keys are interchangeable in a slot. Slot and style are deliberately
// absent - every dedupe() call operates on rows of ONE slot under ONE
// request style, so they cannot distinguish anything within a call.
// Prayer and defence belong in the key: without them all zero-offense
// blessings collapsed and the tradeable preference ate Rada's
// blessing 4 (+2 prayer) in favor of a +1 tradeable blessing.
static class StatKey {
    String category;
    boolean twoh;
    int[] stats;
    int hash;

    StatKey(Gear item) {
        // The element amulets are stat-identical and differ only in the
        // spell they lift: collapsed, the pool kept air and lost fire
        // (field 2026-09-27). Their name keeps them apart.
        String name = item.norm;
        category = item.category + (name.equals("elemental amulet")
            || name.startsWith("amulet of ") && ELEMENTS.contains(name.substring(10)) ? name : "");
        twoh = item.twoh;
        stats = new int[]{
            item.speed, item.offensive.stab, item.offensive.slash,
            item.offensive.crush, item.offensive.magic, item.offensive.ranged,
            item.bonuses.strength, item.bonuses.rangedStrength,
            item.bonuses.magicDamage, item.bonuses.prayer, item.defensive.stab,
            item.defensive.slash, item.defensive.crush, item.defensive.magic,
            item.defensive.ranged, };
        hash = (category.hashCode() * 31 + (twoh ? 1 : 0)) * 31 + Arrays.hashCode(stats);
    }

    public boolean equals(Object other) {
        if (!(other instanceof StatKey)) return false;
        var that = (StatKey) other;
        return hash == that.hash && twoh == that.twoh && category.equals(that.category) && Arrays.equals(stats, that.stats);
    }

    public int hashCode() { return hash; }
}

static boolean betterEquivalent(Req request, Gear candidate, Gear current) {
    boolean co = request.oi.owns(candidate.id);
    boolean currentOwned = request.oi.owns(current.id);
    if (co != currentOwned) return co;
    // Between versions of the SAME item, version state breaks the tie
    // BEFORE tradeability: the tradeable Uncharged twin of a wilderness
    // weapon was shadowing the Charged one, and only Charged fires the
    // +50% passive (field report: craw's bow missing at revenants).
    // Cross-item ties (uncharged glory vs amulet of the damned) must
    // NOT use this - there tradeability/death behavior decides.
    if (candidate.norm.equals(current.norm)) {
        boolean cb = badVersion(candidate);
        if (cb != badVersion(current)) return !cb;
        // Poison tiers stat-tie but are NOT equal in game: the venom
        // is free damage the model does not price. Without this the
        // tie fell to budgetCost and the CHEAPEST (unpoisoned) tier
        // won every dagger/knife family collapse.
        if (candidate.poisonTier() != current.poisonTier()) return candidate.poisonTier() > current.poisonTier();
    }
    // A Rada's blessing beats the god blessing it stat-ties with: the
    // teleports are the free edge (field report 2026-10-19 - the
    // tradeable rule below had been handing the slot to a holy blessing).
    boolean cr = candidate.norm.startsWith("rada's blessing");
    if (cr != current.norm.startsWith("rada's blessing")) return cr;
    // Stat ties prefer the tradeable base item: untradeable stat-clones
    // (fire arrows, locked variants) read as 'cost 0' and would shadow
    // the item players actually recognize.
    if (candidate.tradeable != current.tradeable) return candidate.tradeable;
    // Destroyed-on-ANY-death items (amulet of the damned) lose stat
    // ties everywhere, not just the wilderness - their only edge,
    // enhancing barrows set effects, is not modeled yet (ENGINE-GAPS);
    // without a glory owned they still surface via the owned check.
    boolean cd = dod(candidate);
    if (cd != dod(current)) return !cd;
    // Wilderness risk mode: on stat ties prefer the item with the
    // smaller unavoidable death fee.
    if (request.risky()) {
        long cf = alwaysDeathFee(candidate);
        long currentFee = alwaysDeathFee(current);
        if (cf != currentFee) return cf < currentFee;
    }
    // And prefer a normal-looking version over Broken/Locked/Uncharged
    // states (a 'Broken' Dizana's quiver was winning its stat tie).
    boolean cb = badVersion(candidate);
    if (cb != badVersion(current)) return !cb;
    return budgetCost(request, candidate) < budgetCost(request, current);
}

// The per-death fee this item pays no matter what is protected.
static long alwaysDeathFee(Gear item) {
    if (item.tradeable && !dod(item)) return 0; // priced by the kept-slot ranking instead
    if (isConvertible(item)) return 0; // protectable - may ride a kept slot
    return costFor(item);
}

static boolean badVersion(Gear item) {
    String version = item.ver;
    return version.contains("broken") || version.contains("locked") || version.contains("uncharged") || version.contains("inactive");
}

static String signature(Kit kit) {
    var builder = new StringBuilder();
    for (Slot slot : Slot.values()) {
        Gear item = kit.get(slot);
        builder.append(slot.name()).append('=');
        if (item != null) builder.append(item.id);
        builder.append(';');
    }
    return builder.toString();
}

@AllArgsConstructor
static class SearchState {
    EnumMap<Slot, Gear> gear;
    @Getter
    int cost;
    @Getter
    double score;
    @Getter
    long riskGp;
    // Total droppable value with NOTHING protected. The RISK_RESERVE
    // sorts on this, not riskGp: early partials all tie at riskGp 0
    // (the first worn items ride the kept slots), so a riskGp reserve
    // just re-kept the score leaders and the cheap line still starved.
    @Getter
    long potentialRiskGp;

    SearchState(EnumMap<Slot, Gear> gear, int cost) { this(gear, cost, 0.0, 0L, 0L); }
}
}
