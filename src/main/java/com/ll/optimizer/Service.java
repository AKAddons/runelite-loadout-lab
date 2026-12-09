package com.ll.optimizer;

import com.ll.data.*;
import static com.ll.data.Json.text;
import com.ll.engine.*;
import lombok.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.*;
import java.util.regex.*;
import com.ll.engine.Incoming.Taken;
import com.ll.engine.Optimizer.*;
import static com.ll.data.Slot.*;
import static com.ll.engine.Style.*;
import static com.ll.engine.Result.*;
import static com.ll.engine.Mechanics.*;
import static com.ll.engine.MultiTool.*;
import static com.ll.engine.PrayerBonuses.*;
import static com.ll.engine.Prayers.*;
import static com.ll.engine.RaidBoosts.*;
import static com.ll.engine.RangedAmmo.*;
import static com.ll.optimizer.Service.OptimizeMode.*;
import static java.lang.Math.*;
import java.util.stream.Collectors;
import static java.util.Collections.*;
import static com.ll.data.RequiredGear.*;
import static com.ll.engine.Optimizer.*;
import static com.ll.engine.MaxCapeSims.*;

// Runs BiS searches off the game threads and caches results.
// <p>Caching (founding requirement): results are keyed PER STYLE by
// (collection fingerprint, monster id, levels, f2p, ..., style, that style's
// pins) - the fingerprint changes iff ownership changes, so a cache hit is
// always current, and per-style state (pins) never invalidates the other
// styles' answers. LRU-bounded.
// <p>Each query answers TWO questions per style: the best set you OWN, and
// the best set that exists in the game - so the panel can show how close
// your gear is to the ceiling.
// <p>Threading: optimize() is CPU work - it runs on a single daemon worker,
// never the EDT or client thread. Callbacks are NOT thread-marshalled here;
// UI callers wrap in SwingUtilities.invokeLater.
public class Service {
static org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Service.class);

// Per-STYLE entries (a monster query stores three).
static final int CACHE_MAX = 192;

// Which point of the offence/defence frontier to show - the dev-mode
// prototype of ISS-01M5G5CZC9SK46499FACRSJ8ZT. Andrew 2026-10-21:
// "balance = maximizing the DTPS/DPS ratio in an optimized way, tanky =
// minimum DTPS" - Balanced takes the least damage per damage dealt.
public enum OptimizeMode {
    MAX_DPS, BALANCED, TANKY
}

// Frontier sweep weights, as multiples of maxDps/incoming; the 10.0
// extreme reaches the genuine minimum-intake end (491b6c0).
static double[] SWEEP_ALPHAS = {0.3, 0.7, 1.5, 3.0, 10.0};

// What a defensive mode did to the shown set: the DPS it gave up and
// the damage taken it cut, whole percents vs the max-DPS set - or, when
// it kept that set, why (reason non-null).
@AllArgsConstructor
public static class ModeTrade {
    public final OptimizeMode mode;
    public final int dpsLossPct;
    public final int dmgCutPct;
    public final String reason;
}

// One step on a slot ladder: the item, the set's DPS and damage taken
// with it swapped in, and whether you own it.
@RequiredArgsConstructor
public static class Step {
    public final Gear item;
    public final double dps;
    public final double dtps;
    public final boolean owned;
    // The ammo a weapon step brings when it changes the worn ammo
    // (ISS-01M5H2AH8ERQG471AZY3S67FKW); null otherwise.
    public final Gear with;
    // The shield a one-handed weapon step brings when it changes the
    // worn one (weapon + offhand vs a two-hander, ISS-01M5JFG00G1BS82X9X2QNZZC7S).
    public Gear offhand;
    // A group step's dps for EACH member (index-aligned with the roster):
    // the card shows its own mob's number, the group figure ranks
    // (ISS-01M5PE4TZXTGJAQA1YXNRKPEDW). Null on a solo ladder.
    public double[] pm;
    // The swapped set behind a solo step: what the card adopts when an
    // owned step outranks the worn item (ISS-01M5PKSQBAP823XNC13QBW8830).
    Result set;
}

// A slot's ladder (ISS-01M5GE9EJSX6YWCKMSYEWKZ132): the steps just above
// the worn item (any item, closest first) and just below (owned only,
// closest first), ranked by the mode the set was picked for. Shown in
// game as the slot's "swaps".
@RequiredArgsConstructor
public static class Ladder {
    // Steps each way by default...
    static final int RUNGS = 2;
    // ...and always this many beside the worn item when the steps exist.
    static final int SPOTS = 2 * RUNGS;
    // ...and this many further steps each way kept for the strip's
    // "more" pages (ISS-01M5QD7PNMCMNRZD92RPRMHWRP, Andrew 2026-10-24: "an
    // option to 'show more' on the ladder to see more alternatives").
    static final int MORE = 10;
    // Priced with the spec (the ring slot): the hovers say so.
    public boolean spec;
    // The steps past up/down, closest first - the pages after the strip.
    public List<Step> upMore = List.of();
    public List<Step> downMore = List.of();
    // Scored across a group search's members, HP-weighted, on the
    // group's shared kit (ISS-01M5JAGFEJ5QHXE37B37XM8HJJ).
    public boolean group;
    // The worn item's dps per member on a group ladder (null solo).
    public double[] perMob;
    // The weapon slot only: every step the strip could show, best first,
    // for the "All weapons" list (ISS-01M5PE4TZXTGJAQA1YXNRKPEDW).
    public List<Step> all;
    // The magic weapon slot only: the same steps split by kind - powered
    // staves and autocast staves, each around the worn weapon (Andrew
    // 2026-10-24: "for magic just show two lads: a powered and a non
    // powered one so we don't need to do the math of combining them").
    // Null elsewhere, and for a kind with no step.
    public Ladder powered;
    public Ladder autocast;

    // How many steps up and down to show (ISS-01M5H13V0TVF58RHPHT8WQ1GFP,
    // Andrew 2026-10-21: "when the user has bis show the 4 preceding"):
    // two each way, a short side's spare spots going to the other.
    static int[] spots(int above, int below) {
        int up = min(RUNGS, above);
        int down = min(RUNGS, below);
        up += min(SPOTS - up - down, above - up);
        down += min(SPOTS - up - down, below - down);
        return new int[]{up, down};
    }

    public final OptimizeMode mode;
    public final double bdps;
    public final double taken;
    public final List<Step> up;
    public final List<Step> down;
}

// Per-style outcome: your best owned sets, the game-wide best set, and
// the strongest special-attack weapon for each - owned and game-wide.
public static class Pick {
    // The defensive mode's trade on the Yours side; null on Max DPS.
    public ModeTrade modeTrade;
    // GWD protection CARRIED on each side (worn on the way in, swapped
    // off for the fight) - also in the bench; empty away from GWD.
    public List<Gear> protection = List.of();
    public List<Gear> gameProtection = List.of();
    public Map<Slot, Ladder> ladder = Map.of();
    // The carried spec weapon's swaps, ranked by DPS added; null when
    // no spec is carried (ISS-01M5HCS725N7XVVBC7CMK6Y43A).
    public Ladder specLadder;
    public final List<Result> owned;
    public final Result overall;
    public final Special spec;
    public final Gear specWeapon;
    public final double specExpectedDamage;
    public final double sda;
    final Special gameSpec;
    // The BiS spec as passed in, so the Worn view keeps the BiS spec gain.
    final Spec gs;
    public final Gear gameSpecWeapon;
    public final double gameSpecExpectedDamage;
    public final double gsda;
    // The prayers/boost YOUR numbers assume ("Deadeye + Ranging potion").
    public final String boostLabel;
    // The ceiling assumption for game best ("Rigour + Ranging potion").
    public final String gbl;
    // What the boss does back to you in the shown owned set (nullable);
    // a group's mode re-wear resets it (modeCard).
    public Taken incoming;
    // Same, in the game-best set - the BiS side's DTPS (nullable).
    public final Taken gameIncoming;
    // The INVENTORY vs this mob on the Yours side: the trip plan's
    // items not currently worn (spec weapon first).
    public List<Gear> bench;
    // Same, for the BiS side's kit.
    public final List<Gear> gameBench;
    // True when the Yours half is something the CARRIED KIT can
    // actually assemble mid-trip (or no kit ran, so the shared set IS
    // the trip). False marks a tab-only fallback - "what this style
    // could do if you geared for it" - which must never win the mob
    // row (field bug 2026-08-06: the vents row showed a whole ranged
    // set on a melee kit with Inventory 3).
    public final boolean okb;
    // Same contract for the BiS half.
    public final boolean gkb;
    // Slots of the Yours set where some item in the game beats the
    // worn one with the rest of the set fixed - no gold border there
    // (Andrew, field 2026-09-27: an occult on a Fire Bolt card).
    public Set<Slot> beaten = Set.of();
    // The shown sets' damage per attack (Dist) for their kill time.
    public double[] hd, gameHitDist;
    // Why a carried swap picked by kind rides (item id -> the rule's note).
    public Map<Integer, String> swapNotes = Map.of(), gameSwapNotes = Map.of();
    // The Multi card rows (tool key -> per-target result) when the
    // switch is on and the mob is fought in multi; null otherwise.
    public Map<String, Pick> multiTools;
    // The Yours side's request, kept so the Worn card scores the equipped
    // gear under the same assumptions; and that score (null = no worn card).
    public Req req;
    public Result worn;
    // What the Worn card put on out of the inventory (a switch tab's set).
    public List<Gear> switches = List.of();
    public Function<Kit, Taken> takenBy;

    // The Worn view's styles: only those the worn gear has a result in,
    // or the picks unchanged when it has none (no Worn button then).
    public static Map<Style, Pick> wornSeat(Map<Style, Pick> picks) {
        // The Multi tool rows are optimized sets, not worn gear, so they hide too.
        Map<Style, Pick> seat = new EnumMap<>(Style.class);
        picks.forEach((style, pick) -> { if (pick != null && pick.worn != null) seat.put(style, pick.wornView()); });
        return seat.isEmpty() ? picks : seat;
    }

    // The Worn side as a card source: the worn set alone - no swaps,
    // spec or strips, its bench only a switch tab's carried pieces -
    // with the BiS set and spec kept, and what
    // the boss does back to the worn set (its healing feeds the kill time).
    public Pick wornView() {
        Pick view = new Pick(List.of(worn), overall, null, gs, boostLabel, gbl,
            takenBy == null ? null : takenBy.apply(worn.kit), null, switches, null, true, true);
        view.worn = worn;
        // A switch tab's Inventory row is what was put on out of the inventory.
        view.swapNotes = new HashMap<>();
        for (Gear item : switches) view.swapNotes.put(item.id, text("worn.switch"));
        view.hd = worn.hd;
        return view;
    }

    Pick(List<Result> owned, Result overall,
        Spec spec, Spec gameSpec, String boostLabel, String gbl,
        Taken incoming, Taken gameIncoming, List<Gear> bench, List<Gear> gameBench,
        boolean okb, boolean gkb) {
        this.okb = okb;
        this.gkb = gkb;
        this.bench = bench == null ? List.of() : bench;
        this.gameBench = gameBench == null ? List.of() : gameBench;
        this.boostLabel = boostLabel;
        this.gbl = gbl;
        this.incoming = incoming;
        this.gameIncoming = gameIncoming;
        this.owned = owned;
        this.overall = overall;
        this.spec = spec == null ? null : spec.spec;
        specWeapon = spec == null ? null : spec.weapon;
        specExpectedDamage = spec == null ? 0 : spec.expectedDamage;
        sda = spec == null ? 0 : spec.gain;
        gs = gameSpec;
        this.gameSpec = gameSpec == null ? null : gameSpec.spec;
        gameSpecWeapon = gameSpec == null ? null : gameSpec.weapon;
        gameSpecExpectedDamage = gameSpec == null ? 0 : gameSpec.expectedDamage;
        gsda = gameSpec == null ? 0 : gameSpec.gain;
    }
}

static final double EPS = 1e-9;
final Tables data;
final Optimizer optimizer = new Optimizer();

// The equipped set under a card's Yours request; null when the card has
// none or the gear cannot attack in that style.
public Result wornResult(Pick pick, Kit kit) {
    if (pick == null || pick.req == null || kit == null) return null;
    return new Optimizer().wear(data, pick.req, kit);
}

// The Worn card for one style. On the worn weapon's own tab it is what
// is equipped; on a tab that weapon cannot attack in it is the switch
// (Andrew 2026-12-09: "Switches on other tabs"): each carried weapon for
// the style in turn over the worn gear, then the carried piece with the
// biggest gain until none helps, and the best of those sets.
public void wear(Pick pick, Kit kit, List<Gear> carried) {
    if (pick == null) return;
    Result best = wornResult(pick, kit);
    pick.switches = new ArrayList<>();
    if (best == null && kit != null && pick.req != null) {
        var scorer = new Optimizer();
        for (Gear weapon : carried) {
            if (!weapon.isWeaponFor(pick.req.style)) continue;
            Result set = scorer.wear(data, pick.req, withSwap(kit, weapon));
            for (boolean better = set != null; better;) {
                better = false;
                Kit from = set.kit;
                for (Gear swap : carried) {
                    Kit trial = swap.slot == WEAPON ? null : withSwap(from, swap);
                    Result tried = trial == null ? null : scorer.wear(data, pick.req, trial);
                    if (tried != null && tried.net > set.net + EPS) {
                        set = tried;
                        better = true;
                    }
                }
            }
            if (set != null && (best == null || set.net > best.net)) best = set;
        }
        if (best != null) for (Gear item : best.kit.items()) if (kit.get(item.slot) != item) pick.switches.add(item);
    }
    pick.worn = best;
}

// Stamp the Yours set's beaten slots on a fresh result.
Pick verified(Pick result, Context ctx, Req own, Req game) {
    Tables dataset = ctx.dataset;
    result.req = own;
    // What the boss does back to a given set under this card's prayer and levels (the Worn card's).
    if (own != null) result.takenBy = kit -> inc(own.monster, kit, ctx, own.style);
    if (own != null && game != null && !emptyBest(result.owned)) result.beaten = optimizer.beatenSlots(dataset, own, game, result.owned.get(0));
    if (own != null && !emptyBest(result.owned)) result.hd = hd(dataset, own, result.owned.get(0));
    if (game != null && result.overall != null) result.gameHitDist = hd(dataset, game, result.overall);
    result.swapNotes = avasNotes(result.bench);
    result.gameSwapNotes = avasNotes(result.gameBench);
    return result;
}

// The shown set's damage per attack at the card's spell
// (ISS-01M655THWG41VPTM1ZTRA5B3YE); null unless it reproduces the card's
// expected hit.
static double[] hd(Tables data, Req request, Result shown) {
    String spell = shown.getSpellName();
    if (spell != null) for (Spell s : data.spells) if (s.name.equals(spell)) request = request.withSpell(s);
    var calc = new Calc();
    double[] dist = calc.hd(request, shown.kit);
    return dist != null && Math.abs(Dist.mean(dist) - shown.eh) <= 1e-6 * Math.max(1, shown.eh) ? dist : null;
}

// Roster fan-out pool (field fix 2026-07-17: a 15-mob raid ran ~90
// independent optimize() calls serially - THE wall, not the kit
// search). Small and near-minimum priority so the client thread never
// starves; each task builds its own LoadoutOptimizer because the
// optimizer's internal Calc is stateful. Fixed size rather
// than sized to the host: the Plugin Hub bans java.lang.Runtime, so
// availableProcessors() is unavailable - 4 min-priority daemon threads
// clear the serial wall without oversubscribing a modest machine.
// The 4 is also what the #14014 review thread was told, so it stays 4
// until a widening is deliberately decided and re-verified - a wider
// pool rode along uninvited once (2026-08-05, reverted same day).
static final int ROSTER_POOL_SIZE = 4;
final ExecutorService rosterPool = Executors.newFixedThreadPool( ROSTER_POOL_SIZE, r -> {
            var t = new Thread(r, "loadout-lab-roster");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY + 1);
            return t;
        });
final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
    var t = new Thread(r, "loadout-lab-optimizer");
    t.setDaemon(true);
    // A full search pegs a core for seconds; at default priority that
    // competes with the client thread for CPU (field report: the game
    // felt choppy while recomputing). Background-priority compute only.
    t.setPriority(Thread.MIN_PRIORITY + 1);
    return t;
});

// Lazily-built free-to-play view of the dataset (gear filtered by the members flag).
volatile Tables f2pData;

// Supersession: every bestPerStyle call takes a fresh ticket; an
// in-flight computation checks it at each checkpoint and abandons
// itself the moment a newer request exists (toggling slayer/f2p/risk
// mid-load must not make the new answer wait behind the stale one,
// nor let stale results flash in). Panel-driven: only the newest
// request ever matters.
final AtomicLong requestSeq = new AtomicLong();

// Results cached PER STYLE, not per query: pins are per-style state, so
// pinning a melee item must not throw away the ranged and magic answers
// (a pin toggle was recomputing all three - the reported-choppy path).
// The key is the query key minus pins, plus the style and ITS pins.
final Map<String, Pick> cache = new LinkedHashMap<>(32, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, Pick> eldest) { return size() > CACHE_MAX; }
    };

public Service(Tables data) { this.data = data; }

// Compute, per melee/ranged/magic: the best OWNED set and the game-wide
// best set against a monster. Cached; the callback runs on the worker
// thread on a miss and synchronously on a hit.
public void bestPerStyle( Mob monster, Levels rl, Levels boostedLevels,
    Prayers pu, Profile requirements, Owned owned, int collectionFingerprint,
    ComputeParams p, Map<Style, Set<Integer>> ebs, Set<Integer> di,
    Map<Style, Map<Slot, Integer>> pinnedByStyle, Spell pinnedSpell, int pinnedSpec,
    Set<Integer> poi, Consumer<Map<Style, Pick>> callback) {
    int id = monster.profileId();
    bestPerStyle(monster, buildContext(rl, boostedLevels, pu,
        requirements, owned, collectionFingerprint, p, ebs, di,
        singletonMap(id, pinnedByStyle), singletonMap(id, pinnedSpell),
        singletonMap(id, pinnedSpec), poi), callback);
}

// The single-mob compute on a built context: a synchronous answer when
// every style is cached, else one worker job. A one-mob roster takes
// this road too, its member's own exclusions and sims on the context.
public void bestPerStyle(Mob monster, Context ctx, Consumer<Map<Style, Pick>> callback) {
    String bk = baseKeyFor(monster, ctx);
    Map<Style, Pick> ac = new EnumMap<>(Style.class);
    synchronized (cache) {
        for (Style style : concreteValues()) {
            Pick hit = cache.get(styleKey(bk, style, ctx, monster));
            if (hit == null) {
                ac = null;
                break;
            }
            ac.put(style, hit);
        }
    }
    if (ac != null) {
        callback.accept(ac);
        return;
    }
    submit(ticket -> computeAllStyles(monster, ctx, ticket), () -> new EnumMap<>(Style.class),
        "compute failed for {}", monster.name, callback);
}

// One compute on the worker under a fresh ticket: abandoned when
// superseded while queued, mid-flight (a null answer) or after it. A
// throw must still answer (the fallback), or the card sits on Computing
// for good (TonyDAnnunzio 2026-10-18).
<T> void submit(LongFunction<T> compute, Supplier<T> fallback, String failure, String name, Consumer<T> callback) {
    long ticket = requestSeq.incrementAndGet();
    worker.execute(() -> {
        if (requestSeq.get() != ticket) return; // superseded while queued
        T results;
        try {
            results = compute.apply(ticket);
        } catch (RuntimeException ex) {
            log.warn(failure, name, ex);
            results = fallback.get();
        }
        if (results == null || requestSeq.get() != ticket) return; // superseded during or after the compute
        callback.accept(results);
    });
}

// Every query-wide value the per-style compute needs, gathered once so
// the roster path can run computeAllStyles for each mob.
static class Context {
    // The page's compute settings as handed in; the fields below are
    // the ones the context derives or normalises from them.
    ComputeParams p;
    Tables dataset;
    Owned eff;
    Levels real;
    Levels boostedLevels;
    Prayers unl;
    public Profile requirements;
    Map<Style, String> boostPicks = Map.of();
    Map<Style, String> prays = Map.of();
    String lock;
    int riskBudget;
    int collectionFingerprint;
    Set<Integer> dreams;
    Set<Integer> protectOnly;
    // The bench size: carried items beyond the worn set; the spec
    // weapon occupies a slot when it differs from the worn weapon.
    int maxSwaps = 1;
    // PER-MOB pins (profileId -> style -> slot -> item), pinned spell
    // and pinned spec, keyed like excludedByMob: a mixed roster reads
    // each member's own (ISS-01M4Y2VJ8DWBBKFR1HP9NR45NG); the single-mob
    // path wraps its three arguments into one-entry maps.
    Map<Integer, Map<Style, Map<Slot, Integer>>> pinsByMob;
    Map<Integer, Spell> spellOf;
    // A pinned SPEC weapon id (0 = auto-pick): forces the spec slot on
    // the card whose style the weapon serves, leaving other styles to
    // pick freely. The pin machinery's carried-slot twin; a roster
    // seats its FIRST member's as the shared spec.
    Map<Integer, Integer> specOf;
    Map<Style, Set<Integer>> excluded;
    // PER-MOB exclusions for rosters, keyed by Monster.profileId()
    // (field decision 2026-07-17): each mob's request carries its own
    // exclusions on top of the global set - the group may still use the
    // item, the excluding mob's answer never does.
    Map<Integer, Map<Style, Set<Integer>>> excludedByMob = Map.of();
    // PER-MOB sims (profileId -> ids): counted as owned for that mob
    // only - the local twin of the global dream items.
    Map<Integer, Set<Integer>> dreamsByMob = Map.of();
    // The defensive mode (single-mob path only; rosters stay Max DPS).
    public OptimizeMode mode = MAX_DPS;
    // This compute's request ticket - the mode sweep bails when superseded.
    long ticket;
}

// The spec-weapon restriction (0 = none): a user PIN forces the spec
// slot to that weapon on EVERY style card, not just its own - specs
// compete cross-style (a ranged Tonalztics is a real spec swap on a
// melee setup; a DWH on a magic set), so a pin that only bound its own
// style read as "the pin doesn't take" when viewing another card
// (field report 2026-08-09). A card the weapon cannot serve shows the
// pinned spec at its honest ~0 (keepZero), never a different auto pick.
static Set<Integer> restrictSpec(Context ctx, Style style, Mob mob) {
    int id = ctx.specOf.getOrDefault(mob.profileId(), 0);
    if (id == 0) return null;
    Gear pinned = ctx.dataset.getGear(id);
    return pinned != null && Special.match(pinned) != null ? singleton(id) : null;
}

// The style's pins for ONE mob (its own profile's). A weapon pin binds
// only the styles its weapon fights with (ISS-01M5TH7V74GYQKRN231XRCM6BE,
// Andrew 2026-10-25: a trident pinned on the Enraged Warden left "only
// ... a magic set" though the bowfa was "a more applicaable range set").
static Map<Slot, Integer> pinsFor(Context ctx, Style style, Mob mob) {
    Map<Style, Map<Slot, Integer>> byStyle = ctx.pinsByMob.get(mob.profileId());
    Map<Slot, Integer> pins = byStyle == null ? Map.of() : byStyle.getOrDefault(style, Map.of());
    Integer weapon = pins.get(WEAPON);
    Gear item = weapon == null ? null : ctx.dataset.getGear(weapon);
    if (item == null || item.isWeaponFor(style)) return pins;
    Map<Slot, Integer> out = new EnumMap<>(pins);
    out.remove(WEAPON);
    return out;
}

static Spell spellFor(Context ctx, Mob mob) {
    return ctx.spellOf.get(mob.profileId());
}

// The per-style pin state that shapes a cached answer: the mob's pins
// and, on magic, its pinned spell.
static String pinKey(Context ctx, Style style, Mob mob) {
    Spell spell = spellFor(ctx, mob);
    return pinsFor(ctx, style, mob).hashCode() + "|" + (style == MAGIC && spell != null ? spell.name : "");
}

// Per-(mob, style, side) optimize results for the roster path, LRU.
// Keyed WITHOUT mode/inventory (they do not shape an optimize), so a
// chip tweak recomputes only the kit - not the ~2x3xN optimizes.
final Map<String, List<Result>> optimizeCache = new LinkedHashMap<String, List<Result>>(256, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, List<Result>> eldest) { return size() > 1024; }
    };

static String optimizeKey(Mob mob, Style style, boolean game, Context ctx) {
    // getId() ALONE collides: a boss's versions share one id (Maggot
    // King's Far/Nearby/Roaring, field report 2026-08-20 - Nearby's
    // cached melee answer was served for the melee-IMMUNE Far row).
    // The version string is the missing discriminator.
    return mob.id + "|" + mob.version + "|" + mob.toaLevel() + mob.team
        + "|" + style.name() + "|" + (game ? "g" : "o") + "|" + ctxKey(ctx) + "|" + dreamsFor(ctx, mob).hashCode()
        + "|" + excludedFor(ctx, style, mob).hashCode() + "|" + pinKey(ctx, style, mob);
}

// The query-wide ctx fields every cache key shares (keys only need
// equality, so the two key builders reuse one middle).
static String ctxKey(Context ctx) {
    return ctx.collectionFingerprint + "|" + Objects.hashCode(ctx.eff.ah) + "|" + ctx.p.f2pOnly + "|" + ctx.p.onTask
        + "|" + ctx.lock + "|" + ctx.unl.key() + "|" + ctx.p.maxTr
        + "|" + ctx.riskBudget + "|" + ctx.p.antifirePotion + "|" + ctx.p.afire + ctx.p.noProtect + "|" + ctx.p.setRules + "|" + ctx.p.sunfireRunes + "|" + ctx.p.multiView + "|" + ctx.p.multiStack + "|" + ctx.p.deathCharge
        + "|" + ctx.p.specWeapon + "|" + ctx.p.wild + "|" + ctx.boostPicks + "|" + ctx.prays
        + "|" + ctx.p.upgradeBudgetGp + "|" + ctx.protectOnly.hashCode()
        // Levels participate in the key so a boost/level-up invalidates.
        + "|" + ctx.real + "|" + ctx.boostedLevels + "|" + ctx.p.kourendElite;
}

// One roster optimize (a pool task): LRU-cached; a hit hands out a
// fresh list copy so downstream mutation never poisons the cache.
List<Result> optimizeCached(Mob mob, Style style, boolean game,
    Context ctx, Req req, long ticket) {
    String key = optimizeKey(mob, style, game, ctx);
    synchronized (optimizeCache) {
        List<Result> cached = optimizeCache.get(key);
        if (cached != null) return new ArrayList<>(cached);
    }
    if (requestSeq.get() != ticket) return null; // superseded - stop burning cores
    var local = new Optimizer();
    List<Result> best = local.optimize(ctx.dataset, req);
    polish(local, ctx.dataset, req, best);
    synchronized (optimizeCache) { optimizeCache.put(key, new ArrayList<>(best)); }
    return best;
}

// One side's polished optimize for a card: a style card's through the
// optimize cache (mode and bench are not in its key, so a flip of either
// reuses it), a multi tool's direct - as is a miss the ticket abandoned.
List<Result> sideBest(boolean game, Context ctx, Req req, ToolPick tool) {
    List<Result> best = tool == null ? optimizeCached(req.monster, req.style, game, ctx, req, ctx.ticket) : null;
    if (best == null) {
        best = optimizer.optimize(ctx.dataset, req);
        polish(optimizer, ctx.dataset, req, best);
    }
    return best;
}

// The displayed set's finish, shared by every optimize site: top up
// DPS-neutral empty slots and required utility (verified DPS-neutral).
static void polish(Optimizer opt, Tables dataset, Req req, List<Result> best) {
    if (!best.isEmpty()) {
        best.set(0, opt.fillDpsNeutralSlots(dataset, req, best.get(0)));
        best.set(0, opt.ensureRequiredUtility(dataset, req, best.get(0)));
    }
}

// The single-mob post-passes on a roster shown set (field reports
// 2026-08-09): the Dizana's quiver relocation and the mandatory-recoil
// swap (a Zulrah roster recommended sets with no recoil gear). Runs on
// the phase-1 sets and again on whatever the kit merge shows.
Result postPass(Context ctx, Req req, Result shown) {
    return optimizer.ensureRequiredUtility(ctx.dataset, req, optimizer.relocateQuiverAmmo(ctx.dataset, req, shown));
}

// The dream items for ONE mob: global sims plus that mob's own.
static Set<Integer> dreamsFor(Context ctx, Mob mob) {
    Set<Integer> local = ctx.dreamsByMob.get(mob.profileId());
    if (local == null || local.isEmpty()) return ctx.dreams;
    Set<Integer> merged = new HashSet<>(ctx.dreams);
    merged.addAll(withPairedAmmo(local));
    return merged;
}

// The style's exclusions for ONE mob: global plus that mob's own.
static Set<Integer> excludedFor(Context ctx, Style style, Mob mob) {
    Set<Integer> global = ctx.excluded.getOrDefault(style, Set.of());
    Map<Style, Set<Integer>> bm = ctx.excludedByMob.get(mob.profileId());
    Set<Integer> per = bm == null ? null : bm.get(style);
    if (per == null || per.isEmpty()) return global;
    Set<Integer> merged = new HashSet<>(global);
    merged.addAll(per);
    return merged;
}

// One multi tool through the per-style pipeline: BARRAGE pins Ice
// Barrage (Ice Burst under 94), CHINS the best owned chinchompa (the
// ceiling black), VENATOR the charged bow. Yours only when the player
// owns the tool and, for the spell, its runes. Null when the account
// cannot cast any burst.
Pick multiToolResult(Mob monster, Context ctx, MultiTool tool) {
    var pick = new ToolPick();
    boolean ownedSide;
    if (tool == BARRAGE) {
        int magic = ctx.boostedLevels.magic;
        String name = magic >= 94 ? "Ice Barrage" : "Ice Burst";
        pick.spell = ctx.dataset.spells.stream() .filter(sp -> sp.name.equals(name)).findFirst().orElse(null);
        if (pick.spell == null || magic < pick.spell.mag) return null;
        ownedSide = SpellRunes.premiumRunesOwned(name, ctx.eff);
    } else {
        // The owned scan canonicalises a charged bow onto its uncharged id,
        // so either id proves the bow; the pin always wears the charged one.
        int[] ids = tool == VENATOR ? new int[]{VENATOR_BOW, VENATOR_BOW_UNCHARGED}
            : tool == HALLOWFELL ? new int[]{HALLOWFELL_SWORD} : CHIN_IDS;
        int weapon = ids[0];
        ownedSide = false;
        for (int id : ids) {
            if (ctx.eff.owns(id) || dreamsFor(ctx, monster).contains(id)) {
                weapon = tool == VENATOR ? VENATOR_BOW : id;
                ownedSide = true;
                break;
            }
        }
        pick.pins = Map.of(WEAPON, weapon);
        pick.gamePins = Map.of(WEAPON, ids[0]);
    }
    return styleResultFor(monster, ctx, tool.style, pick, ownedSide);
}

// One style's answer: both sides, spec, incoming, bench. The multi
// tools run through it with their pins; ownedSide false skips Yours
// (a tool the player does not own).
Pick styleResultFor(Mob monster, Context ctx, Style style, ToolPick tool, boolean ownedSide) {
        Boost supplied = suppliedBoost(monster);
        StylePlan plan = stylePlan(ctx, style, supplied);
        Levels sl = plan.levels;
        String boostLabel = plan.label;
        Levels gameLevels = plan.gameLevels;
        String gbl = plan.gameLabel;
        // Dreams are pretend-owned; a positive upgrade budget also
        // admits anything buyable within it (total spend, tracked
        // by the beam).
        Req ownedRequest = ownedRequestFor(ctx, monster, style, sl, tool);
        // The displayed set: top up DPS-neutral empty slots with
        // prayer/defensive gear (verified not to change the DPS).
        List<Result> ob = ownedSide ? sideBest(false, ctx, ownedRequest, tool) : new ArrayList<>();
        // A defensive mode swaps the shown set for its frontier pick
        // BEFORE spec, incoming and bench, so every downstream number
        // describes the set the card shows. Style cards only - a
        // Multi tool's pinned weapon is its own question.
        ModeTrade modeTrade = tool != null || ctx.mode == MAX_DPS || ob.isEmpty()
            ? null : applyMode(ctx, ownedRequest, ob, monster, ctx.ticket, optimizer);
        // The swaps strips, and the set made to wear its own owned upgrades
        // first (ISS-01M5PKSQBAP823XNC13QBW8830, Andrew 2026-10-24: "if it
        // is SIM IT AS THE MAIN SET"): the search's beam can miss a set one
        // swap away, the strip prices every swap, so an owned step above
        // the worn item is adopted BEFORE spec, incoming and bench read the
        // set. The strips are extras: one that fails is logged and dropped,
        // never the card (2026-10-22: a strip's NPE blanked every style it
        // touched).
        Map<Slot, Ladder> lads = null;
        if (tool == null && ownedSide && !ob.isEmpty()) {
            try {
                lads = adoptOwnedSteps(ctx, ownedRequest, ob, monster);
            } catch (RuntimeException ex) {
                log.warn(text("swaps.strip"), monster.name, style, ex);
            }
        }
        if (ownedSide && !ob.isEmpty()) preferAtHand(ctx, ownedRequest, ob, monster);
        // The ceiling: every obtainable item, no quest/level gating -
        // but computed at the player's own levels, so the comparison
        // percentage isolates the GEAR gap.
        // ALL_STANDARD ignores ownership for eligibility, but the
        // candidate dedupe prefers OWNED analogs on stat ties - so
        // the game-best card shows YOUR god d'hide coif, not an
        // arbitrary god's, and the BiS border matches by id.
        Req gr = gameRequestFor(ctx, monster, style, gameLevels, tool);
        List<Result> gb = sideBest(true, ctx, gr, tool);
        // GWD protection (ISS-01M5G9KPDQWBR014Z10F79B29T): the route's
        // gods worn when free, the rest carried - and carried protection
        // takes its Inventory slots before the spec weapon does.
        List<String> gods = tool != null ? List.of() : ctx.p.gods;
        List<Gear> protection = protect(ctx, ownedRequest, ob, gods, monster, ctx.mode != MAX_DPS);
        List<Gear> gameProtection = protect(ctx, gr, gb, gods, monster, false);
        // The fight's swaps (ISS-01M5VCXYGF51P5NJCDNC1QJZD1): Cerberus' spectral spirit shield for the
        // summoned souls - carried before the spec weapon takes a slot.
        Map<Integer, String> swapNotes = new HashMap<>(), gameSwapNotes = new HashMap<>();
        List<Gear> swaps = tool != null ? new ArrayList<>() : fightSwaps(ctx, ownedRequest, monster, ob, true, swapNotes);
        List<Gear> gs2 = tool != null ? new ArrayList<>() : fightSwaps(ctx, gr, monster, gb, false, gameSwapNotes);
        int ss = ctx.maxSwaps - protection.size() - swaps.size();
        int gss = ctx.maxSwaps - gameProtection.size() - gs2.size();
        // Bench 0 = strictly one worn set: no spec swap is carried.
        Set<Integer> specPin = restrictSpec(ctx, style, monster);
        Spec spec = ownedSide && ss >= 1 && ctx.p.specWeapon
            ? seat(arbitrateLightbearer(ctx.dataset, ownedRequest, ob, ctx.eff, specPin), ss) : null;
        Spec gameSpec = gss >= 1 && ctx.p.specWeapon
            ? seat(arbitrateLightbearer(ctx.dataset, gr, gb, null, specPin), gss) : null;
        // The defensive story of the shown set: what the boss does back
        // to you, at your REAL levels under the style's prayer (protection up).
        Taken incoming = inc(monster, ob.isEmpty() ? null : ob.get(0).kit, ctx, style);
        Taken gameIncoming = inc(monster, gb.isEmpty() ? null : gb.get(0).kit, ctx, style);
        List<Gear> bench = specBenchOf(spec, ob);
        bench.addAll(protection);
        bench.addAll(swaps);
        // The BiS side's inventory mirrors it (field fix 2026-07-18:
        // a single mob's BiS view showed no carried spec).
        List<Gear> gameBench = specBenchOf(gameSpec, gb);
        gameBench.addAll(gameProtection);
        gameBench.addAll(gs2);
        Pick result = verified(new Pick( ob, gb.isEmpty() ? null : gb.get(0), spec, gameSpec,
            boostLabel, gbl, incoming, gameIncoming, bench, gameBench, true, true), ctx, ownedRequest, gr);
        result.modeTrade = modeTrade;
        result.protection = protection;
        result.gameProtection = gameProtection;
        result.swapNotes.putAll(swapNotes);
        result.gameSwapNotes.putAll(gameSwapNotes);
        if (lads != null) {
            if (spec != null && !ob.isEmpty()) {
                try {
                    ringLadderWithSpec(ctx, ownedRequest, ob.get(0), spec, monster, specPin, lads);
                } catch (RuntimeException ex) {
                    log.warn("ring strip failed for {} {}", monster.name, style, ex);
                }
            }
            result.ladder = lads;
            if (spec != null) {
                try {
                    result.specLadder = specLadderFor(ctx, ownedRequest, ob.get(0), spec.weapon);
                } catch (RuntimeException ex) {
                    log.warn("spec strip failed for {} {}", monster.name, style, ex);
                }
            }
        }
        return result;
        // Store per style as computed - even a superseded job donates
        // the styles it finished.
}

// The query-wide cache key for one monster (per-style state layered on
// top by styleKey). Centralised so the fast path and computeAllStyles
// can never drift into split/colliding cache buckets.
static String baseKeyFor(Mob monster, Context ctx) {
    // The invocation level scales the monster's defence but not its id
    // (found 2026-08-09: optimizeKey carried it, this key did not, so
    // flipping the Invocation chip served the previous level's cache).
    // The VERSION is the same lesson (found 2026-08-20): a boss's
    // versions share one id, so Far/Nearby/Roaring collided.
    return monster.id + "|" + monster.version + "|" + monster.toaLevel() + monster.team + "|" + ctxKey(ctx)
        + "|" + dreamsFor(ctx, monster).hashCode() + "|" + ctx.maxSwaps
        + "|" + ctx.specOf.getOrDefault(monster.profileId(), 0) + "|" + ctx.mode.name() + "|" + ctx.p.gods;
}

Map<Style, Pick> computeAllStyles( Mob monster, Context ctx, long ticket) {
    ctx.ticket = ticket;
    String bk = baseKeyFor(monster, ctx);
    // The styles' owned and BiS optimizes side by side on the pool, a
    // roster's pass A for one mob; the cards below read them back from
    // the optimize cache (a style already on the card cache is a hit).
    if (passA(List.of(monster), ctx, ticket) == null) return null;
        Map<Style, Pick> results = new EnumMap<>(Style.class);
        for (Style style : concreteValues()) {
            if (requestSeq.get() != ticket) return null; // superseded mid-flight - abandon between styles
            // Styles cache independently: a pin or per-set exclusion on
            // one style leaves the other two answers standing.
            String styleKey = styleKey(bk, style, ctx, monster);
            Pick cs;
            synchronized (cache) { cs = cache.get(styleKey); }
            if (cs != null) {
                results.put(style, cs);
                continue;
            }
            // DETECT assumes the best boost the player OWNS (drink what
            // you bring), never below what is already live - unless the
            // RAID supplies its own (CoX overload+, ToA salts). A picked
            // tier beats both (Andrew 2026-09-02: the picker owns it).
            Pick styleResult = styleResultFor(monster, ctx, style, null, true);
            synchronized (cache) { cache.put(styleKey, styleResult); }
            results.put(style, styleResult);
        }
    if (ctx.p.multiView && MultiMobs.isMultiAble(monster) && !results.isEmpty()) {
        // The Multi card (Andrew 2026-10-19): the three multi tools, each a
        // per-target result with the tool pinned, cached beside the styles.
        Map<String, Pick> tools = new LinkedHashMap<>();
        for (MultiTool tool : MultiTool.values()) {
            String key = styleKey(bk, tool.style, ctx, monster) + "|" + tool.key;
            Pick row;
            synchronized (cache) { row = cache.get(key); }
            if (row == null) {
                row = multiToolResult(monster, ctx, tool);
                if (row == null) continue;
                synchronized (cache) { cache.put(key, row); }
            }
            tools.put(tool.key, row);
        }
        results.values().iterator().next().multiTools = tools;
    }
    return results;
}

// Sweep defense weights over the max-DPS set to trace the offence/
// defence frontier, pick the mode's point, swap it into ownedBest[0],
// and say what it cost. Only where the damage-taken model covers the
// monster (full or curated) - a partial number would steer the pick by
// the attacks it leaves out. A group's sweep task passes its own
// optimizer (the shared one's calculator is stateful).
ModeTrade applyMode(Context ctx, Req ownedRequest,
    List<Result> ob, Mob monster, long ticket, Optimizer opt) {
    OptimizeMode mode = ctx.mode;
    Result md2 = ob.get(0);
    Taken base = inc(monster, md2.kit, ctx, ownedRequest.style);
    if (Incoming.NONE.equals(base.coverage)) return new ModeTrade(mode, 0, 0, "no damage data");
    if (Incoming.PARTIAL.equals(base.coverage)) return new ModeTrade(mode, 0, 0, "partial damage data");
    double d0 = md2.dps;
    double i0 = base.tot;
    if (d0 <= 0 || i0 <= 0.05) return new ModeTrade(mode, 0, 0, "takes ~0 damage");
    List<Result> frontier = new ArrayList<>();
    frontier.add(md2);
    // Candidate pools depend on weight > 0, not its size: build once.
    CandidatePools pools = null;
    for (double alpha : SWEEP_ALPHAS) {
        if (requestSeq.get() != ticket) return null; // superseded mid-sweep
        Req weighted = ownedRequest.withDefenseWeight(alpha * d0 / i0);
        if (pools == null) pools = opt.preparePools(ctx.dataset, weighted);
        List<Result> out = opt.optimize(ctx.dataset, weighted, pools);
        if (!out.isEmpty()) {
            polish(opt, ctx.dataset, weighted, out);
            frontier.add(out.get(0));
        }
    }
    // Scored as rungs: the mode's own ranking (compareRungs - Tanky the
    // least DTPS, Balanced the least DTPS/DPS, ties to the higher DPS).
    Result picked = md2;
    var pr = new Step(null, d0, i0, false, null);
    for (Result candidate : frontier) {
        var rung = rungOf(ctx, monster, ownedRequest.style, candidate);
        if (compareRungs(mode, rung, pr) > 0) {
            picked = candidate;
            pr = rung;
        }
    }
    if (picked == md2) return new ModeTrade(mode, 0, 0, NO_SAFER);
    ob.set(0, picked);
    return new ModeTrade(mode, (int) round((1 - picked.dps / d0) * 100), (int) round((1 - pr.dtps / i0) * 100), null);
}

// applyMode's verdict when the sweep finds nothing safer. The data
// verdicts before it also stop a group member's re-wear; this one does not.
static final String NO_SAFER = "no safer set";

// A set scored for the mode's ranking: its DPS and its damage taken.
static Step rungOf(Context ctx, Mob mob, Style style, Result r) {
    return new Step(null, r.net, inc(mob, r.kit, ctx, style).tot, false, null);
}

// Every worn slot's ladder for the shown Yours set: each swap scored by
// the active mode (Andrew 2026-10-21: "same objective as the active
// mode"), two steps up from any item, two down from owned ones.
Map<Slot, Ladder> ladderFor(Context ctx, Req request, Result shown, Mob monster) {
    Map<Slot, Ladder> lads = new EnumMap<>(Slot.class);
    boolean scoresDamage = ctx.mode != MAX_DPS;
    double taken = inc(monster, shown.kit, ctx, request.style).tot;
    Set<Integer> dreams = dreamsFor(ctx, monster);
    for (Slot slot : Slot.values()) {
        if (shown.kit.get(slot) == null) continue;
        var base = new Step(shown.kit.get(slot), shown.net, taken, true, null);
        List<Step> candidates = new ArrayList<>();
        boolean weapon = slot == WEAPON;
        for (Result swap : optimizer.slotSwaps(ctx.dataset, request, shown, slot)) {
            Gear item = swap.kit.get(slot);
            double dtps = scoresDamage ? inc(monster, swap.kit, ctx, request.style).tot : taken;
            var rung = new Step(item, swap.net, dtps, ctx.eff.owns(item.id) || dreams.contains(item.id),
                weapon ? brought(swap.kit, shown.kit, AMMO) : null);
            rung.offhand = weapon ? brought(swap.kit, shown.kit, SHIELD) : null;
            rung.set = swap;
            candidates.add(rung);
        }
        if (weapon) candidates = foldStaffFamilies(candidates, base.item);
        Ladder ladder = rankSteps(ctx.mode, request.style, base, candidates, shown.net, taken);
        if (ladder != null) {
            if (weapon) {
                ladder.all = allRanked(ctx.mode, request.style, candidates);
                splitByKind(ladder, ctx.mode, request.style, base, candidates, shown.net, taken);
            }
            lads.put(slot, ladder);
        }
    }
    return lads;
}

// The ring slot's ladder priced WITH the spec (ISS-01M65RVX7GAEXPRYHWW529ZQ19,
// Andrew 2026-10-30: "when i sim lightbearer i'm not seeing how it compares
// with my ring swaps"): each step's dps is its set plus what the spec adds
// with that ring on, less what it adds now, so the stat-less Lightbearer
// (doubled regen) stands against the dps rings and a worn Lightbearer's
// rivals show what they would cost. Each step hovers "with the spec".
void ringLadderWithSpec(Context ctx, Req request, Result shown, Spec spec,
    Mob monster, Set<Integer> rt, Map<Slot, Ladder> lads) {
    if (request.pinnedFor(RING) != null || shown.kit.get(RING) == null) return;
    boolean scoresDamage = ctx.mode != MAX_DPS;
    double taken = inc(monster, shown.kit, ctx, request.style).tot;
    Set<Integer> dreams = dreamsFor(ctx, monster);
    var base = new Step(shown.kit.get(RING), shown.net, taken, true, null);
    List<Result> steps = new ArrayList<>(optimizer.slotSwaps(ctx.dataset, request, shown, RING));
    Kit lb = lightbearerSwap(ctx.dataset, shown.kit, singletonList(request), ctx.eff);
    Result lbSet = lb == null ? null : new Calc().calculate(request, lb);
    if (lbSet != null) steps.add(lbSet);
    List<Step> candidates = new ArrayList<>();
    for (Result swap : steps) {
        Spec sp = bestSpec(ctx.dataset, request, swap, ctx.eff, rt, rt != null);
        Gear item = swap.kit.get(RING);
        double dtps = scoresDamage ? inc(monster, swap.kit, ctx, request.style).tot : taken;
        var rung = new Step(item, swap.net + (sp == null ? 0 : sp.gain) - spec.gain, dtps,
            ctx.eff.owns(item.id) || dreams.contains(item.id), null);
        rung.set = swap;
        candidates.add(rung);
    }
    Ladder ladder = rankSteps(ctx.mode, request.style, base, candidates, shown.net, taken);
    if (ladder != null) {
        ladder.spec = true;
        lads.put(RING, ladder);
    }
}

// The solo card's lads, the set first made to wear its own owned
// upgrades (ISS-01M5PKSQBAP823XNC13QBW8830, Andrew 2026-10-24: "it's still
// doing the thing for whisperer where it things a mystic smoke battlestaff
// is an upgrade. so if it is SIM IT AS THE MAIN SET"): while a step the
// strip rates above the worn item under the mode is yours - owned or
// simmed - the shown set becomes that step's set and the lads are
// rebuilt from it, a few rounds at most.
Map<Slot, Ladder> adoptOwnedSteps(Context ctx, Req request,
    List<Result> ob, Mob monster) {
    Map<Slot, Ladder> lads = ladderFor(ctx, request, ob.get(0), monster);
    // An adopted step obeys the Wilderness risk cap (field report
    // 2026-10-26: a 75k cap showed a 14.3m set). A task's set rules are
    // kept already: slotSwaps offers no step that breaks them.
    Guard risk = Guard.of(ctx.dataset, request);
    for (int round = 0; round < 3; round++) {
        Step best = null;
        for (var entry : lads.entrySet()) {
            Ladder ladder = entry.getValue();
            Gear pinned = ob.get(0).kit.get(entry.getKey());
            if (pinned != null && request.isPinned(pinned.id)) continue; // the player's own word for the slot: the strip may rate it, never replace it
            var worn = new Step(null, ladder.bdps, ladder.taken, true, null);
            for (Step rung : ladder.up) {
                if (rung.owned && rung.set != null && compareRungs(ctx.mode, rung, worn) > 0
                    && (risk == null || !risk.vetoes(rung.set.kit, null))
                    && (best == null || compareRungs(ctx.mode, rung, best) > 0)) {
                    best = rung;
                }
            }
        }
        if (best == null) return lads;
        ob.set(0, best.set);
        lads = ladderFor(ctx, request, best.set, monster);
    }
    return lads;
}

// A worn item kept only in storage gives way to a same-slot, same-stats
// twin at hand (ISS-01M5ZS534AA325AZ0DW97B5G33, Andrew 2026-10-27: "guthix
// d'hide boots are in my costume room and sara d'hide boots are in my
// inventory. since they ahve the same stats and the god item attribution
// is not relevant") - never where the god is the point (a GWD route), and
// only when the swap passes the request's own rules at no dps cost.
void preferAtHand(Context ctx, Req request, List<Result> ob, Mob monster) {
    if (ctx.eff.ah == null || !ctx.p.gods.isEmpty()) return;
    Result shown = ob.get(0);
    Kit kit = shown.kit;
    Guard risk = Guard.of(ctx.dataset, request);
    for (Slot slot : Slot.values()) {
        Gear worn = kit.get(slot);
        if (worn == null || !ctx.eff.owns(worn.id) || ctx.eff.ah(worn.id)
            || request.isPinned(worn.id)) continue;
        for (Gear twin : ctx.dataset.items(slot)) {
            if (twin.id == worn.id || !ctx.eff.ah(twin.id) || !sameStats(twin, worn)
                || !eligible(ctx.dataset, request, twin)) continue;
            Kit trial = kit.with(slot, twin);
            if (risk != null && risk.vetoes(trial, null)) continue;
            if (request.setRules != null && !request.setRules.holds(trial)) continue;
            kit = trial;
            break;
        }
    }
    if (kit == shown.kit) return;
    Result swapped = new Calc().calculate(request, kit);
    if (swapped != null && swapped.net >= shown.net - EPS) ob.set(0, swapped.withPurchaseCost(shown.purchaseCost));
}

static boolean sameStats(Gear a, Gear b) {
    return a.twoh == b.twoh && a.speed == b.speed && a.offensive.same(b.offensive)
        && a.defensive.same(b.defensive) && a.bonuses.same(b.bonuses);
}

// The magic weapon ladder's two kinds (ISS-01M5PKSQBAP823XNC13QBW8830):
// powered staves and autocast staves, each ranked around the worn weapon
// by the same rule, sharing the "All weapons" list. Other styles, and the
// other slots, have one ladder.
static void splitByKind(Ladder ladder, OptimizeMode mode, Style style, Step worn,
    List<Step> candidates, double bdps, double taken) {
    if (style != MAGIC) return;
    List<Step> powered = new ArrayList<>();
    List<Step> autocast = new ArrayList<>();
    for (Step rung : candidates) (rung.item.poweredStaff ? powered : autocast).add(rung);
    ladder.powered = kindOf(ladder, rankSteps(mode, style, worn, powered, bdps, taken));
    ladder.autocast = kindOf(ladder, rankSteps(mode, style, worn, autocast, bdps, taken));
}

static Ladder kindOf(Ladder parent, Ladder kind) {
    if (kind != null) {
        kind.group = parent.group;
        kind.perMob = parent.perMob;
        kind.all = parent.all;
    }
    return kind;
}

static Pattern BATTLESTAFF = Pattern.compile(text("re.bstaff"));
static Pattern MYSTIC = Pattern.compile(text("re.mystic"));

// The twin that stands for a base weapon: the mystic staff for an
// <element> battlestaff, the (e) for a trident (ISS-01M5PTHS4MAVKFB8C1QXF0KTS1,
// Andrew 2026-10-24: "combine trident of the seas/swamp and their (e)
// version - those have the same damage just hold a different number of
// charges"); null for every other weapon.
static String twinOf(String name) {
    Matcher staff = BATTLESTAFF.matcher(name);
    if (staff.matches()) return "mystic " + staff.group(1) + " staff";
    return name.equals("trident of the seas") || name.equals("trident of the swamp") ? name + " (e)" : null;
}

// The base a twin stands for; null when the name is no twin.
static String baseOf(String name) {
    Matcher m = MYSTIC.matcher(name);
    if (m.matches()) return m.group(1) + " battlestaff";
    String base = name.endsWith(" (e)") ? name.substring(0, name.length() - 4) : "";
    return twinOf(base) != null ? base : null;
}

// A weapon and its twin are one weapon to the strip (Andrew 2026-10-24:
// "just consider that as the same weapon and if the user has the mystic
// version use that and if they don't sim the other but don't waste both
// slots with the results in the ladder"): the worn one stands for the
// pair, else the OWNED twin, else the base - a twin's sim rung never sits
// beside its base.
static List<Step> foldStaffFamilies(List<Step> rungs, Gear worn) {
    Map<String, Step> byName = new HashMap<>();
    for (Step rung : rungs) byName.put(rung.item.norm, rung);
    String wn = worn == null ? "" : worn.norm;
    List<Step> kept = new ArrayList<>(rungs.size());
    for (Step rung : rungs) {
        String name = rung.item.norm;
        String twin = twinOf(name);
        String base = baseOf(name);
        Step tr = twin == null ? null : byName.get(twin);
        boolean drop = twin != null ? wn.equals(twin) || tr != null && tr.owned
            : base != null && !rung.owned && (wn.equals(base) || byName.containsKey(base));
        if (!drop) kept.add(rung);
    }
    return kept;
}

// The weight a style's shared kit gives each member
// (ISS-01M5PKSQBAP823XNC13QBW8830, Andrew 2026-10-24: "it is missing
// trident of the seas in this calculation which is even better because it
// allows the whole set to use arceuss"): its kit weight where the style
// is how the member is fought - the side's best set's style, or one within
// 5% of it - and a thousandth of it where it is not, so the Warden's Core
// you melee has next to no say in the magic kit, yet a member fought
// another way still gets a valid set in this style (its pinned weapon is
// still worth carrying, a kit nobody fights with still answers).
static final double STYLE_BAND = 0.95;
static final double OTHER_STYLE_SHARE = 0.001;

static double[] styleUseWeights(List<Mob> mobs, Style style, Map<Style, List<List<Result>>> bbs) {
    int n = mobs.size();
    double[] weights = new double[n];
    for (int j = 0; j < n; j++) {
        double own = dpsOf(bbs.get(style), j);
        double top = 0;
        for (List<List<Result>> bests : bbs.values()) top = max(top, dpsOf(bests, j));
        boolean fought = own > 0 && own >= STYLE_BAND * top;
        weights[j] = kitWeight(mobs.get(j)) * (fought ? 1 : OTHER_STYLE_SHARE);
    }
    return weights;
}

static double dpsOf(List<List<Result>> bests, int j) {
    return bests == null || j >= bests.size() || emptyBest(bests.get(j)) ? 0 : bests.get(j).get(0).net;
}

// Every side's shared-spec options together, best trip value first
// (ISS-01M5PVHNZDC61B019S782QN0PJ, Andrew 2026-10-24, Royal Titans: "it's
// recommending dark bow spec on royal titans i feel like a chally spec
// would be much better"): the trip carries ONE spec weapon, so a primary
// weighs the meleed titans' chally against the out-of-reach pair's dark
// bow, not just its own side's list.
static List<Spec[]> tripSpecOptions(Map<Style, Side> sides, List<Mob> mobs) {
    double[] weights = hpWeights(mobs);
    List<Spec[]> all = new ArrayList<>();
    for (Side side : sides.values()) all.addAll(side.specOptions);
    all.sort(Comparator.comparingDouble((Spec[] option) -> tripValue(option, weights)).reversed());
    return all;
}

// A kill slower than this counts as this long in a trip's time: a member
// the set cannot damage neither vetoes the set nor drops out.
static final double KILL_CAP = 600;

// A member's say in a group's objective (ISS-01M6415DTE84ZZ45C4YD3MZRBJ,
// Andrew 2026-10-29: the kit ranks by total trip time): minus its weighted
// kill time, hp / net dps capped at KILL_CAP, so the higher sum still
// wins. The weight already carries its hp (kitWeight, specWeight), so
// the term is weight / net: the trip's seconds times the group weight.
static double worth(double net, double weight, Mob mob) {
    double cap = KILL_CAP / max(1, mob.hitpoints);
    return -weight * (net <= EPS ? cap : min(1 / net, cap));
}

// Every member's spec weight: the trip's spec currency - a spec-only
// member (the Warden's Core) counts in full here and nowhere else.
static double[] hpWeights(List<Mob> mobs) {
    double[] weights = new double[mobs.size()];
    for (int j = 0; j < weights.length; j++) weights[j] = specWeight(mobs.get(j));
    return weights;
}

static final int ALL_STEPS = 24;

// Every step the strip could show, best first, owned ahead on ties
// (ISS-01M5PE4TZXTGJAQA1YXNRKPEDW, Andrew 2026-10-24: "it should evaluate
// all options and show the result of all based on dps").
static List<Step> allRanked(OptimizeMode mode, Style style, List<Step> candidates) {
    List<Step> all = new ArrayList<>(candidates);
    Comparator<Step> order = (a, b) -> compareRungs(mode, a, b);
    all.sort(order.reversed().thenComparing(Comparator.comparing((Step r) -> !r.owned)));
    return all.size() > ALL_STEPS ? new ArrayList<>(all.subList(0, ALL_STEPS)) : all;
}

// The item a swapped set brings in a slot the worn set does not already
// fill with it (a weapon step's ammo or offhand); null otherwise.
static Gear brought(Kit swapped, Kit worn, Slot slot) {
    Gear item = swapped.get(slot);
    Gear had = worn.get(slot);
    return item != null && (had == null || item.id != had.id) ? item : null;
}

// The steps around the worn item: up from any item, down from your own,
// closest first, five columns by the fill rule. Equal under the mode,
// the item's own stats decide (ISS-01M5H9KGF4FSAM5DR1XSD9F9RX, Andrew
// 2026-10-22: Torva tied Bandos on one max hit, and a whole band of
// boots folded into Boots of the Eye). Null when there is no step.
static Ladder rankSteps(OptimizeMode mode, Style style, Step base, List<Step> candidates,
    double bdps, double taken) {
    Comparator<Step> order = (a, b) -> compareRungs(mode, a, b);
    // No style (the spec ladder): the mode alone ranks the steps.
    Comparator<Step> stats = style == null ? (a, b) -> 0 : (a, b) -> compareStats(style, a, b);
    Comparator<Step> full = order.thenComparing(stats);
    List<Step> above = new ArrayList<>();
    List<Step> below = new ArrayList<>();
    for (Step rung : candidates) {
        int vw = full.compare(rung, base);
        if (vw > 0) {
            above.add(rung);
        } else if (vw < 0 && rung.owned) below.add(rung);
    }
    // Closest first. Up keeps one step per result - its best-stats
    // item; down is your own gear, so equal results stand side by
    // side and only stat-identical twins fold (owned, then cheaper).
    Comparator<Step> tb = Comparator.comparing((Step r) -> !r.owned) .thenComparingInt(r -> r.item.cost());
    above.sort(order.thenComparing(stats.reversed()).thenComparing(tb));
    below.sort(full.reversed().thenComparing(tb));
    List<Step> up = closest(above, order);
    List<Step> down = closest(below, full);
    int[] spots = Ladder.spots(up.size(), down.size());
    if (up.isEmpty() && down.isEmpty()) return null;
    var ladder = new Ladder(mode, bdps, taken, up.subList(0, spots[0]), down.subList(0, spots[1]));
    ladder.upMore = up.subList(spots[0], up.size());
    ladder.downMore = down.subList(spots[1], down.size());
    return ladder;
}

// A group search's swaps (ISS-01M5JAGFEJ5QHXE37B37XM8HJJ, Andrew 2026-10-22: "ladder
// view is disabled for group searches but i think it should be
// included" - scored by "The whole group"): each slot of what each member
// WEARS for the style - the kit-backed set where the kit answers
// (ISS-01M5QJMTBRNAWX5WT7NRJD8JWC, Andrew 2026-10-24: "melee dps is
// calcing to 4.44 with nox halberd but ladder is showing 6.06") - swapped
// for every member, the DPS averaged by the weights that picked the kit
// (side.weights). The strip's worn item is the one most members wear in
// the slot. One strip for the group.
Map<Slot, Ladder> groupLadderFor(Context ctx, Side side, List<Mob> mobs,
    List<Map<Style, Pick>> pm, Style style) {
    Map<Slot, Ladder> lads = new EnumMap<>(Slot.class);
    if (side == null || side.shared == null) return lads;
    int n = side.rq.size();
    double[] weight = new double[n];
    Result[] base = new Result[n];
    double total = 0;
    double bdps = 0;
    Set<Integer> dreams = new HashSet<>();
    double[] perMob = new double[n];
    for (int j = 0; j < n; j++) {
        Pick shown = pm.get(j).get(style);
        base[j] = shown == null || shown.owned.isEmpty() ? null : shown.owned.get(0);
        weight[j] = side.weights[j];
        dreams.addAll(dreamsFor(ctx, mobs.get(j)));
        if (base[j] != null) {
            total += weight[j];
            bdps += base[j].net * weight[j];
            perMob[j] = base[j].net;
        }
    }
    if (total <= 0) return lads;
    bdps /= total;
    for (Slot slot : Slot.values()) {
        Gear worn = mostWorn(base, slot);
        if (worn == null) continue;
        Map<Integer, double[]> sums = new LinkedHashMap<>();
        Map<Integer, double[]> pmd = new HashMap<>();
        Map<Integer, Gear> items = new HashMap<>();
        List<Set<Integer>> takeable = new ArrayList<>();
        for (int j = 0; j < n; j++) {
            if (base[j] == null) continue;
            Set<Integer> offered = new HashSet<>();
            for (Result swap : optimizer.slotSwaps(ctx.dataset, side.rq.get(j), base[j], slot)) {
                Gear item = swap.kit.get(slot);
                if (item == null) continue; // a swap with nothing in the slot is no step (never again a lost roster)
                offered.add(item.id);
                if (item.id == worn.id) continue; // the strip's worn item: a member wearing another reads its own card
                items.putIfAbsent(item.id, item);
                sums.computeIfAbsent(item.id, k -> new double[1])[0] += swap.net * weight[j];
                // Each member's own number for the step: its card shows
                // that, the group figure ranks (ISS-01M5PE4TZXTGJAQA1YXNRKPEDW).
                pmd.computeIfAbsent(item.id, k -> new double[n])[j] = swap.net;
            }
            // slotSwaps skips a member's own item: wearing it is no refusal.
            Gear own = base[j].kit.get(slot);
            if (own != null) offered.add(own.id);
            if (side.rq.get(j).setRules != null) takeable.add(offered);
        }
        // A group step is one swap for everyone: under a task's rules, one
        // a member cannot take is no step, not a 0 averaged in on its card.
        for (Set<Integer> offered : takeable) sums.keySet().retainAll(offered);
        List<Step> candidates = new ArrayList<>();
        for (var entry : sums.entrySet()) {
            int id = entry.getKey();
            var rung = new Step(items.get(id), entry.getValue()[0] / total, 0,
                ctx.eff.owns(id) || dreams.contains(id), null);
            rung.pm = pmd.get(id);
            candidates.add(rung);
        }
        var wr2 = new Step(worn, bdps, 0, true, null);
        wr2.pm = perMob;
        if (slot == WEAPON) candidates = foldStaffFamilies(candidates, worn);
        Ladder ladder = rankSteps(MAX_DPS, style, wr2, candidates, bdps, 0);
        if (ladder != null) {
            ladder.group = true;
            ladder.perMob = perMob;
            if (slot == WEAPON) {
                ladder.all = allRanked(MAX_DPS, style, candidates);
                splitByKind(ladder, MAX_DPS, style, wr2, candidates, bdps, 0);
            }
            lads.put(slot, ladder);
        }
    }
    return lads;
}

// The item most members wear in a slot; null when none does.
static Gear mostWorn(Result[] base, Slot slot) {
    Map<Integer, int[]> counts = new HashMap<>();
    Gear best = null;
    int most = 0;
    for (Result result : base) {
        Gear item = result == null ? null : result.kit.get(slot);
        if (item != null && ++counts.computeIfAbsent(item.id, k -> new int[1])[0] > most) {
            most = counts.get(item.id)[0];
            best = item;
        }
    }
    return best;
}

// The carried spec's swaps (ISS-01M5HCS725N7XVVBC7CMK6Y43A, Andrew
// 2026-10-22: "not seeing the ladder view for the spec weapon slot"):
// every spec weapon scored alone by the card's own pick - the DPS it
// adds over just attacking - any item above the carried one, your own
// below, five columns by the slots' fill rule.
Ladder specLadderFor(Context ctx, Req request, Result main, Gear carried) {
    Spec worn = bestSpec(ctx.dataset, request, main, null, Set.of(carried.id), true);
    if (worn == null) return null;
    Set<Integer> dreams = dreamsFor(ctx, request.monster);
    List<Step> candidates = new ArrayList<>();
    for (Gear item : ctx.dataset.items(WEAPON)) {
        if (item.id == carried.id || Special.match(item) == null
            || !eligible(ctx.dataset, request, item)) {
            continue;
        }
        Spec pick = bestSpec(ctx.dataset, request, main, null, Set.of(item.id), true);
        if (pick != null) {
            candidates.add(new Step(item, pick.gain, 0,
                ctx.eff.owns(item.id) || dreams.contains(item.id), null));
        }
    }
    return rankSteps(MAX_DPS, null, new Step(carried, worn.gain, 0, true, null), candidates, worn.gain, 0);
}

// The first SPOTS + MORE distinct steps of an already-sorted list
// (distinct under {@code order}: a step equal to the previous one folds
// into it).
static List<Step> closest(List<Step> sorted, Comparator<Step> order) {
    List<Step> kept = new ArrayList<>();
    for (Step rung : sorted) {
        if (kept.size() == Ladder.SPOTS + Ladder.MORE) break;
        if (kept.isEmpty() || order.compare(rung, kept.get(kept.size() - 1)) != 0) kept.add(rung);
    }
    return kept;
}

// Positive when a's item has the better stats for the style: its rough
// offensive score, then its total defence.
static int compareStats(Style style, Step a, Step b) {
    double sa = a.item.roughScore(style, true);
    double sb = b.item.roughScore(style, true);
    if (abs(sa - sb) > EPS) return sa > sb ? 1 : -1;
    return Integer.compare(defenceOf(a.item), defenceOf(b.item));
}

static int defenceOf(Gear item) {
    Stats d = item.defensive;
    return d.stab + d.slash + d.crush + d.magic + d.ranged;
}

// Positive when a is better under the mode: Max DPS by DPS; Tanky by
// least damage taken; Balanced by least DTPS/DPS - DPS breaks ties.
static int compareRungs(OptimizeMode mode, Step a, Step b) {
    if (mode == TANKY && abs(a.dtps - b.dtps) > EPS) return a.dtps < b.dtps ? 1 : -1;
    if (mode == BALANCED) {
        double ra = a.dps <= 0 ? Double.POSITIVE_INFINITY : a.dtps / a.dps;
        double rb = b.dps <= 0 ? Double.POSITIVE_INFINITY : b.dtps / b.dps;
        if (abs(ra - rb) > 1e-12 && !(Double.isInfinite(ra) && Double.isInfinite(rb))) return ra < rb ? 1 : -1;
    }
    return abs(a.dps - b.dps) <= EPS ? 0 : a.dps > b.dps ? 1 : -1;
}

// One side's GWD protection: wear the free ones into best[0], return
// what must be carried (empty when the monster is not on a GWD route).
// Under a defensive mode "free" also means no more damage taken - a
// DPS-neutral god item must not undo the set Tanky/Balanced picked.
List<Gear> protect(Context ctx, Req request,
    List<Result> best, List<String> gods, Mob monster, boolean defensive) {
    if (gods.isEmpty() || best.isEmpty()) return new ArrayList<>();
    Result worn = optimizer.wearGodItems(ctx.dataset, request, best.get(0), gods);
    if (!defensive || inc(monster, worn.kit, ctx, request.style).tot
        <= inc(monster, best.get(0).kit, ctx, request.style).tot + EPS) {
        best.set(0, worn);
    }
    return new ArrayList<>(optimizer.carriedGodItems(ctx.dataset, request, best.get(0).kit, gods));
}

// What the boss does back to you in this worn set, at REAL levels under
// the style's prayer (protection up) - null loadout answers null. Twin
// owned/game call sites in both compute paths share it.
static Taken inc(Mob mob, Kit worn, Context ctx, Style style) {
    int[] dm = defending(style, prayerLabelFor(ctx, style, ctx.real, ctx.unl), ctx.real.defence, ctx.real.magic);
    return worn == null ? null : Incoming.calculate(mob, worn, dm[0], dm[1], ctx.p.afire, ctx.p.noProtect ? -1 : ctx.real.prayer);
}

// The fight's swap gear beside the set: on Yours the first one you own or sim,
// on the ceiling the first; never one the set already wears.
static List<Gear> fightSwaps(Context ctx, Req request, Mob mob, List<Result> best,
    boolean owned, Map<Integer, String> notes) {
    List<Gear> out = new ArrayList<>();
    if (best.isEmpty()) return out;
    for (int id : swapIds(mob)) {
        Gear item = ctx.dataset.getGear(id);
        Gear worn = item == null ? null : best.get(0).kit.get(item.slot);
        if (item != null && out.isEmpty() && (!owned || ctx.eff.owns(id) || dreamsFor(ctx, mob).contains(id)) && (worn == null || worn.id != id)) out.add(item);
    }
    for (RequiredGear.Carried rule : swaps(mob)) {
        if (!"fastRanged".equals(rule.category)) continue;
        Gear w = fastRanged(ctx, request, mob, owned);
        Gear worn = best.get(0).kit.weapon();
        if (w != null && (worn == null || worn.id != w.id) && out.stream().noneMatch(g -> g.id == w.id)) {
            out.add(w);
            notes.put(w.id, rule.note);
        }
    }
    return out;
}

// "retrieves the switch's arrows or bolts" on a carried Ava's device.
static Map<Integer, String> avasNotes(List<Gear> bench) {
    Map<Integer, String> notes = new HashMap<>();
    for (Gear g : bench) if (avasDevice(g)) notes.put(g.id, text("retrieves.the"));
    return notes;
}

// The best 2-tick-on-rapid ranged weapon (speed 3: darts, knives, the
// blowpipe) for a fight's adds (ISS-01M65N6WS5N2V9TQC0MJ03NKY8, field report:
// Hespori's sprouts) - owned (or simmed) on the Yours side, any in the
// game for BiS, ranked by its dps against the mob alone.
static Gear fastRanged(Context ctx, Req request, Mob mob, boolean owned) {
    Req rr = request.withStyle(RANGED);
    var calc = new Calc();
    Gear best = null;
    double bd = 0;
    for (Gear w : ctx.dataset.items(WEAPON)) {
        if (!w.standardGear || w.speed != 3 || !w.isWeaponFor(RANGED) || !rr.getRp().canWear(w)) continue;
        if (owned && !ctx.eff.owns(w.id) && !dreamsFor(ctx, mob).contains(w.id)) continue;
        Result r = calc.calculate(rr, new Kit(Map.of(WEAPON, w)));
        if (r != null && r.dps > bd) {
            bd = r.dps;
            best = w;
        }
    }
    return best;
}

// One side's bench for the single-mob path: the spec weapon when the
// shown set does not already wear it.
static List<Gear> specBenchOf(Spec spec, List<Result> best) {
    List<Gear> bench = new ArrayList<>();
    if (spec != null && spec.weapon != null && !best.isEmpty() && (best.get(0).kit.weapon() == null
            || best.get(0).kit.weapon().id != spec.weapon.id)) {
        bench.add(spec.weapon);
        if (spec.offhand != null) bench.add(spec.offhand);
    }
    return bench;
}

// Gather the query-wide state one compute needs. Shared by the single-
// mob (bestPerStyle) and roster (bestPerStyleAcross) entry points so the
// two can never disagree on levels, cache keys, or candidate eligibility.
Context buildContext( Levels rl, Levels boostedLevels, Prayers pu,
    Profile requirements, Owned owned, int collectionFingerprint,
    ComputeParams p, Map<Style, Set<Integer>> ebs, Set<Integer> di,
    Map<Integer, Map<Style, Map<Slot, Integer>>> pinsByMob,
    Map<Integer, Spell> spellOf, Map<Integer, Integer> specOf, Set<Integer> poi) {
    var ctx = new Context();
    ctx.p = p;
    // Here, not on the single-mob road only: a group runs the modes too
    // (ISS-01M64GNB852CBYVVWE29A9HJK4), its raid book recompute as well.
    ctx.mode = OptimizeMode.valueOf(p.optimizeMode);
    ctx.maxSwaps = max(0, p.maxSwaps);
    ctx.pinsByMob = pinsByMob == null ? Map.of() : pinsByMob;
    ctx.spellOf = spellOf == null ? Map.of() : spellOf;
    ctx.specOf = specOf == null ? Map.of() : specOf;
    ctx.excluded = ebs == null ? Map.of() : ebs;
    ctx.dreams = di == null ? Set.of() : withPairedAmmo(di);
    ctx.protectOnly = poi == null ? Set.of() : poi;
    ctx.lock = p.spellbookLock == null ? "" : p.spellbookLock;
    ctx.real = rl == null ? boostedLevels : rl;
    ctx.boostedLevels = boostedLevels;
    // A free world has no members prayers - F2P caps the book (audit A3.5).
    ctx.unl = p.f2pOnly ? F2P : pu == null ? ALL : pu;
    // The budget only matters when risk-constrained; pin it otherwise so
    // flipping the dropdown with the cap off cannot split the cache.
    ctx.riskBudget = p.maxTr >= 0 ? p.riskBudgetGp : Req.RISK_GP;
    ctx.dataset = p.f2pOnly ? f2pView() : data;
    // Owned ornament/locked variants count as their base item.
    ctx.eff = new Owned( ctx.dataset.canonicalizeOwned(owned.quantities), owned.bankScanned,
        owned.ah == null ? null : ctx.dataset.canonicalizeOwned(owned.ah.stream()
            .collect(Collectors.toMap(id -> id, id -> 1, Integer::sum))).keySet());
    ctx.requirements = requirements;
    ctx.boostPicks = p.boostPicks == null ? Map.of() : p.boostPicks;
    ctx.prays = p.prays == null ? Map.of() : p.prays;
    ctx.collectionFingerprint = collectionFingerprint;
    return ctx;
}

// The roster answer: one shared set per style, chosen for the best
// AVERAGE dps across the mobs (field decision 2026-07-17), with a per-mob
// display bundle for that set (index-aligned with the mob list).
@AllArgsConstructor
public static class RosterResult {
    public final List<Mob> mobs;
    public final List<Map<Style, Pick>> pm;
    // The one book the whole group computed under ("" = none pinned)
    // and why - the plates and the stand-down read it
    // (ISS-01M5PB4R0MP149NXWNFSEEHVP8).
    public final String groupBook;
    public final String bookReason;
}

// The group's one spellbook: the lock already set (the player's chip,
// Cure Me, a fight book) stands; else the book the magic-using
// autocasters demand - the heaviest HP-weighted magic when they
// disagree; else Arceuus while thralls or Death Charge are on, so the
// summons stay up and magic casts from powered staves (Andrew
// 2026-10-24: "the spellbook has to be one total choice for everything").
@AllArgsConstructor
static class GroupBook {
    final String book;
    public final String reason;
    // The first pass's picks disagree with the book: run again under it.
    final boolean recompute;
}

GroupBook groupBook(List<Mob> mobs, List<Map<Style, Pick>> pm, Context ctx) {
    if (!ctx.lock.isEmpty()) return new GroupBook(ctx.lock, "", false);
    // Per demanded book: the mob carrying the most of its magic, and its spell.
    Map<String, String> who = new LinkedHashMap<>();
    Map<String, String> what = new LinkedHashMap<>();
    Map<String, Double> heaviest = new HashMap<>();
    List<Integer> demanding = new ArrayList<>();
    boolean autocast = false;
    // A PINNED spell is the player's own word: its book is never argued
    // down by the summons.
    boolean pd = false;
    for (int j = 0; j < mobs.size(); j++) {
        Result magic = ownedMagic(pm.get(j));
        String spell = magic == null ? null : magic.getSpellName();
        if (spell == null) continue; // no magic set, or a powered staff: casts on any book
        autocast = true;
        String book = bookOf(ctx.dataset, spell);
        if (book.isEmpty() || !usesMagic(pm.get(j), magic)) continue; // this mob is fought another way: no say in the book
        demanding.add(j);
        pd |= spellFor(ctx, mobs.get(j)) != null;
        double weight = kitWeight(mobs.get(j)) * magic.net;
        if (weight > heaviest.getOrDefault(book, -1.0)) {
            heaviest.put(book, weight);
            Mob mob = mobs.get(j);
            who.put(book, mob.name + (mob.version.isEmpty() ? "" : " (" + mob.version + ")"));
            what.put(book, spell);
        }
    }
    if (who.isEmpty()) {
        if (!ctx.p.thralls && ctx.p.deathCharge <= 0) return new GroupBook("", "", false);
        return new GroupBook("arceuus", text("arceuus.for")
            + text("magic.sets"), autocast);
    }
    // Raids run Arceuus whenever they can (ISS-01M5TMC6SK50VPV8713B33SPPM,
    // Andrew 2026-10-25: "all raids should try to use arceuss+thralls until
    // its not possible"): thralls on every card outweigh one card's
    // autocast; only a spell you pinned moves the book.
    if (ctx.p.raid && (ctx.p.thralls || ctx.p.deathCharge > 0) && !pd) {
        return new GroupBook("arceuus", text("arceuus.for2")
            + text("magic.sets2"), autocast);
    }
    String best = null;
    double bestTotal = -1;
    for (String book : who.keySet()) {
        double total = 0;
        for (int j : demanding) total += kitWeight(mobs.get(j)) * magicDpsUnder(ctx, mobs, j, pm.get(j), book);
        if (total > bestTotal) {
            bestTotal = total;
            best = book;
        }
    }
    String edge = "";
    if (ctx.p.thralls || ctx.p.deathCharge > 0) {
        // Arceuus is favoured, not forced (Andrew 2026-10-24: "favor a
        // powered staff but if a non-powered staff has a supreme result it
        // should be the winner"): powered staves on the magic users plus
        // thralls on EVERY member, against the best autocast book.
        String summons = ctx.p.thralls ? "thralls" : "Death Charge";
        // Weighed where the magic choice is made (Andrew: "if the player
        // needs to run a standard spellbook to use smoke battlestaff on
        // wardens it should correctly pin the standard spellbook"): each
        // magic user's Arceuus cast - a powered staff or a Grasp - plus the
        // thralls on THAT card, never the other ten cards' thralls paying
        // for a Grasp at half the dps (ISS-01M5PHE6WD81W8542RW71EXSHC).
        double thrall = ctx.p.thralls ? ExtraDps.thrallDps(ctx.real.magic) : 0;
        double atl = 0;
        for (int j : demanding) atl += kitWeight(mobs.get(j)) * (arceuusMagicDps(ctx, mobs, j) + thrall);
        String favour = pd ? null : arceuusIfNotBeaten(atl, bestTotal, summons, who.get(best), what.get(best));
        if (favour != null) return new GroupBook("arceuus", favour, autocast);
        edge = String.format(text("arceuus.casts"),
            summons, atl, bestTotal);
    }
    boolean recompute = false;
    for (Map<Style, Pick> results : pm) {
        Result magic = ownedMagic(results);
        if (magic != null && magic.getSpellName() != null && !best.equals(bookOf(ctx.dataset, magic.getSpellName()))) recompute = true;
    }
    var others = new StringBuilder();
    for (String book : who.keySet()) if (!book.equals(best)) others.append(others.length() == 0 ? text("carries.more") : " or ") .append(book);
    if (others.length() > 0) others.append(" book would)");
    return new GroupBook(best, who.get(best) + " wants " + what.get(best) + " - the group runs the " + best
        + " book" + others + edge + text("thralls.and2"), recompute);
}

// The Arceuus side of the group's book, or null when the autocast book
// is strictly ahead: each magic card's Arceuus cast plus its thralls,
// against its autocast on the other book, HP-weighted over the magic
// cards. Ties and near-ties stay Arceuus (Andrew 2026-10-24: "favor a
// powered staff but if a non-powered staff has a supreme result it
// should be the winner").
static String arceuusIfNotBeaten(double at2, double at3, String summons, String who, String what) {
    if (at2 + EPS < at3) return null;
    return String.format(text("arceuus.for3")
        + text("weighted.dps"), summons, who, what, at2, at3);
}

// The mob's best magic set under the Arceuus lock - a powered staff or
// an Arceuus autocast (the Grasp line); 0 when it owns nothing that
// casts there. A pinned spell is dropped: the question is what the
// player would cast on Arceuus.
double arceuusMagicDps(Context ctx, List<Mob> mobs, int j) {
    StylePlan plan = stylePlan(ctx, MAGIC, suppliedAcross(mobs));
    Req request = ownedRequestFor(ctx, mobs.get(j), MAGIC, plan.levels, null)
        .withSpell(null).withSpellbookLock("arceuus");
    List<Result> out = optimizer.optimize(ctx.dataset, request, optimizer.preparePools(ctx.dataset, request));
    return out.isEmpty() ? 0 : out.get(0).net;
}

// The mob's shown owned magic set, or null.
static Result ownedMagic(Map<Style, Pick> results) {
    Pick magic = results.get(MAGIC);
    return magic == null || magic.owned.isEmpty() ? null : magic.owned.get(0);
}

// Magic is how this mob gets fought: nothing else owned beats it.
static boolean usesMagic(Map<Style, Pick> results, Result magic) {
    for (var entry : results.entrySet()) if (entry.getKey() != MAGIC && !entry.getValue().owned.isEmpty() && entry.getValue().owned.get(0).net > magic.net) return false;
    return true;
}

static String bookOf(Tables dataset, String spell) {
    for (Spell s : dataset.spells) if (s.name.equals(spell)) return Names.lower(s.spellbook);
    return "";
}

// This mob's first-pass magic set re-cast under `book`: its own dps on
// its own book, 0 when its staff can cast nothing from the other one.
double magicDpsUnder(Context ctx, List<Mob> mobs, int j, Map<Style, Pick> results, String book) {
    Result magic = ownedMagic(results);
    if (book.equals(bookOf(ctx.dataset, magic.getSpellName()))) return magic.net;
    StylePlan plan = stylePlan(ctx, MAGIC, suppliedAcross(mobs));
    Req request = ownedRequestFor(ctx, mobs.get(j), MAGIC, plan.levels, null) .withSpellbookLock(book);
    Result cast = optimizer.bestSpellFor(ctx.dataset, request, magic.kit, new Calc());
    return cast == null ? 0 : cast.net;
}

// The raid's own boost when EVERY mob is inside the same raid (CoX
// overload+, ToA salts), else null.
static Boost suppliedAcross(List<Mob> mobs) {
    Boost supplied = suppliedBoost(mobs.get(0));
    for (Mob mob : mobs) if (suppliedBoost(mob) != supplied) return null;
    return supplied;
}

// Greedy bench selection: candidates are the per-mob free-best items
// that differ from the shared base; each round carries the item with
// the best HP-weighted marginal gain (every mob wearing its best
// combination of base + carried) until the bench is full or nothing
// gains. Small scale by construction: candidates <= mobs x slots.
// True when a per-mob optimize answer has nothing usable in front.
static boolean emptyBest(List<Result> best) {
    return best == null || best.isEmpty() || best.get(0) == null;
}

// The same-style swap candidate pool: every per-mob free-best item
// that differs from the base in its slot.
static Collection<Gear> swapCandidates(Kit base, List<List<Result>> fb2) {
    LinkedHashMap<Integer, Gear> candidates = new LinkedHashMap<>();
    for (List<Result> best : fb2) {
        if (emptyBest(best)) continue;
        for (Gear item : best.get(0).kit.items()) {
            Gear bi = base.get(item.slot);
            if (bi == null || bi.id != item.id) candidates.putIfAbsent(item.id, item);
        }
    }
    return candidates.values();
}

List<Gear> chooseSwaps(Calc calc, Kit base,
    List<Req> rq, double[] weights, List<List<Result>> fb2, int bfs) {
    List<Gear> carried = new ArrayList<>();
    if (bfs <= 0) return carried;
    Collection<Gear> candidates = swapCandidates(base, fb2);
    double current = hpWeightedTotal(calc, base, carried, rq, weights);
    while (carried.size() < bfs) {
        Gear bp = null;
        double bestTotal = current;
        for (Gear candidate : candidates) {
            if (carried.contains(candidate)) continue;
            carried.add(candidate);
            double total = hpWeightedTotal(calc, base, carried, rq, weights);
            carried.remove(carried.size() - 1);
            if (total > bestTotal + EPS) {
                bestTotal = total;
                bp = candidate;
            }
        }
        if (bp == null) break; // nothing left that helps
        carried.add(bp);
        current = bestTotal;
    }
    return carried;
}

double hpWeightedTotal(Calc calc, Kit base,
    List<Gear> carried, List<Req> rq, double[] weights) {
    double sum = 0;
    for (int j = 0; j < rq.size(); j++) {
        Result worn = calcR(calc, rq.get(j), bestWorn(calc, rq.get(j), base, carried));
        sum += worth(worn == null ? 0 : worn.net, weights[j], rq.get(j).monster);
    }
    return sum;
}

// calculate(), refusing a loadout that wears an item EXCLUDED for
// this mob's request (field decision 2026-07-17: exclusions are
// per-mob - the kit may carry the scythe for the roster, but the
// excluding mob's shown answer never wears it).
// The true upgrade cost of a set: the summed price of pieces the
// player does NOT own (field bug 2026-08-14: kit-backed cards showed
// the WHOLE set's value - calculate() defaults purchaseCost to
// loadout.cost, and only the beam path was overwriting it).
static int unownedValue(Kit kit, Owned owned) {
    if (kit == null) return 0;
    long total = 0;
    for (Gear item : kit.items()) if (owned == null || !owned.owns(item.id)) total += item.cost();
    return (int) min(Integer.MAX_VALUE, total);
}

Result calcR(Calc calc, Req req, Kit kit) {
    if (kit != null) {
        Set<Integer> excluded = req.excludedItems;
        // A per-mob SIM is pretend-owned for THAT mob only (field bug
        // 2026-07-18: a rapier simmed vs one group member leaked into
        // every mob's shared answer) - on the owned side, a loadout may
        // only wear what this request's bank or dreams grant.
        boolean ownedOnly = req.candidateMode == CandidateMode.OWNED_ONLY;
        for (Gear item : kit.items()) {
            if (excluded != null && excluded.contains(item.id)) return null;
            if (ownedOnly && !req.oi.owns(item.id) && !req.isDream(item.id)) return null;
        }
        // A member's PIN binds its own shown set the same way (ISS-
        // 01M4Y2VJ8DWBBKFR1HP9NR45NG): the shared set and the swap
        // passes are dps-greedy, so without this a second member's
        // pin would never be worn against it.
        for (var pin : req.pinnedItems.entrySet()) {
            Gear worn = kit.get(pin.getKey());
            if (worn == null || worn.id != pin.getValue()) return null;
        }
        // So do the set rules and the risk cap: a kit-built set (one style's
        // weapon in another's armour) is a set the search never vetted (field
        // report 2026-10-27: Maggot King melee wore 4 prayer under prayer >= 10).
        if (req.setRules != null && !req.setRules.holds(kit)) return null;
        Guard risk = Guard.of(data, req);
        if (risk != null && risk.vetoes(kit, null)) return null;
    }
    // An auto-spell magic request scores its best autocast, the pick the
    // single-mob optimizer makes (ISS-01M5K9KFJH7EZ0GMAKNGZ4K2JG).
    // Autocasting weapons only (staves, wands): a melee weapon's hand-cast
    // spell must not make magic look viable and reshape the kit.
    if (kit != null && req.style == MAGIC && req.isAutoSpell()
        && kit.weapon() != null && (kit.weapon().categoryLower.contains("staff")
            || kit.weapon().categoryLower.contains("wand"))) {
        Result cast = optimizer.bestSpellFor(data, req, kit, calc);
        // No legal autocast (a melee weapon on a magic card): keep the
        // plain score the roster has always read - a null here reads as
        // "cannot fight this way" and reshapes the whole kit.
        if (cast != null) return cast;
    }
    return calc.calculate(req, kit);
}

// The trip inventory while fighting ONE mob: the roster PLAN (the
// union of what the mobs actually WEAR in their best answers, plus
// the spec weapon) minus what is worn right now. Gear no mob wears
// is not brought at all (field fix 2026-07-17: base-compromise and
// candidate leftovers read as junk at Inventory 20), and a worn item
// never duplicates into the view.
static List<Gear> inventoryFor(Collection<Gear> plan, Gear specC, Kit worn) {
    Set<Integer> wi = worn == null ? Set.of() : worn.ids();
    List<Gear> inventory = new ArrayList<>();
    Set<Integer> packed = new HashSet<>();
    if (specC != null && !wi.contains(specC.id) && packed.add(specC.id)) inventory.add(specC);
    for (Gear item : plan) if (!wi.contains(item.id) && packed.add(item.id)) inventory.add(item);
    return inventory;
}

// A cross-style carry: another style's weapon (+ its ammo when the
// weapon needs slot ammo), worn INTO the primary base set and rolled
// under its OWN style's request - "bring a blowpipe in your melee
// gear". Cost = bench slots consumed; a weapon the bench already
// carries as the spec weapon costs nothing extra.
@AllArgsConstructor
static class Bundle {
    final Style style;
    final List<Gear> items;
    final int cost;
}

// The chosen kit: same-style single swaps + cross-style bundles.
static class KitAnswer {
    final List<Gear> singles = new ArrayList<>();
    final List<Bundle> bundles = new ArrayList<>();
    double total;
    // The set the kit is built on: the primary's shared set, with any
    // piece every set wears in place of its own (chooseKit).
    Kit base;
}

// The mob's own free best, when the kit can actually assemble it -
// every worn item present in the base or carried. This is what makes
// a BIG bench an EASY problem (field insight 2026-07-17): at the
// limit every mob simply wears its own best owned set, exactly.
static Result coverableBest(List<Result> fb, Kit base, List<Gear> carried) {
    if (emptyBest(fb)) return null;
    Set<Integer> have = base.ids();
    for (Gear item : carried) have.add(item.id);
    for (Gear item : fb.get(0).kit.items()) if (!have.contains(item.id)) return null;
    return fb.get(0);
}

// Wear a bundle into the base set; null when it cannot be worn
// honestly (shield under a 2h, projectile weapon with no ammo).
static Kit applyBundle(Kit base, Bundle bundle) {
    Kit out = base;
    for (Gear item : bundle.items) {
        Kit next = withSwap(out, item);
        if (next == null) return null;
        out = next;
    }
    Gear weapon = out.weapon();
    Gear ammo = out.get(AMMO);
    if (weapon != null && ammo != null && !compatible(ammo, weapon)) {
        // The base set's quiver does not fit the swapped weapon -
        // strip it rather than let its bonuses feed a false roll.
        out = out.with(AMMO, null);
    }
    if (!compatible(out.get(AMMO), out.weapon())) return null; // a projectile weapon carried without its ammo
    return out;
}

// Cross-style bundle candidates for a primary base: the other styles'
// shared and per-mob free-best weapons, each offered bare and (when the
// source set wears ammo) with its ammo.
static List<Bundle> bundleCandidates(Style primary, Kit base,
    Gear specC, Map<Style, Side> sides) {
    List<Bundle> out = new ArrayList<>();
    Set<Long> seen = new HashSet<>();
    for (var entry : sides.entrySet()) {
        Style style = entry.getKey();
        if (style == primary) continue;
        List<Kit> sources = new ArrayList<>();
        sources.add(entry.getValue().shared);
        for (List<Result> best : entry.getValue().bests) if (!emptyBest(best)) sources.add(best.get(0).kit);
        for (Kit source : sources) {
            Gear weapon = source.weapon();
            if (weapon == null || (base.weapon() != null && base.weapon().id == weapon.id)) continue;
            Gear ammo = brought(source, base, AMMO);
            int sf = specC != null && specC.id == weapon.id ? 1 : 0;
            if (seen.add(weapon.id * 2L)) out.add(new Bundle(style, singletonList(weapon), max(0, 1 - sf)));
            if (ammo != null && seen.add(weapon.id * 2L + 1)) {
                List<Gear> items = new ArrayList<>();
                items.add(weapon);
                items.add(ammo);
                // The switch's Ava's device rides with arrows or bolts, so
                // the kit never prices it as one more dps swap (Andrew
                // 2026-10-30: "the assembler isn't suggested until like 6
                // swap items are added").
                Gear cape = source.get(CAPE);
                if (retrievable(ammo) && avasDevice(cape) && !avasDevice(base.get(CAPE))) items.add(cape);
                out.add(new Bundle(style, items, max(0, items.size() - sf)));
            }
        }
    }
    return out;
}

// One mob's best answer given the kit: the primary base + singles,
// challenged by every carried bundle rolled under its own style, and
// by any style's FREE BEST the kit can fully assemble - the best of
// every style's shownFor (only its dps is read).
Result kitBest(Calc calc, Kit base, Style primary,
    List<Gear> singles, List<Bundle> bundles, List<Gear> carried, Map<Style, Side> sides, int mi) {
    Result best = null;
    for (Style s : sides.keySet()) best = better(best, shownFor(calc, base, primary, singles, bundles, carried, sides, mi, s));
    return best;
}

// One (mob, style) answer on a kit: the primary style wears the base
// + singles, a bundled style wears its weapon into the base armour, and
// any style whose free best the kit can fully assemble shows it exactly
// (the best of the three, the earlier on ties); null when the style has
// no answer on this kit.
Result shownFor(Calc calc, Kit base, Style primary,
    List<Gear> singles, List<Bundle> bundles, List<Gear> carried,
    Map<Style, Side> sides, int mi, Style s) {
    Side side = sides.get(s);
    Req req = side.rq.get(mi);
    Result result = s == primary ? calcR(calc, req, bestWorn(calc, req, base, singles)) : null;
    for (Bundle bundle : bundles) {
        Kit seeded = bundle.style == s ? applyBundle(base, bundle) : null;
        if (seeded != null) result = better(result, calcR(calc, req, bestWorn(calc, req, seeded, singles)));
    }
    return better(result, coverableBest(side.bests.get(mi), base, carried));
}

// One mob's kit dps, MEMOIZED (field insight 2026-07-17: hone the
// greedy toward dynamic programming): the answer depends only on the
// carried bundles and the carried singles RELEVANT to this mob (items
// worn by some free best of its own), so the key is exactly that -
// testing a candidate against the roster re-evaluates only the mobs
// it could matter to, and repeat evaluations are table lookups.
double evalMobDps(Calc calc, Kit base, Style primary,
    List<Gear> singles, List<Bundle> bundles, String bundlesKey, Map<Style, Side> sides,
    Set<Integer> relevant, int mi, Map<String, Double> memo) {
    List<Gear> rs = new ArrayList<>();
    List<Integer> ids = new ArrayList<>();
    for (Gear item : singles) {
        if (relevant.contains(item.id)) {
            rs.add(item);
            ids.add(item.id);
        }
    }
    sort(ids);
    String key = mi + "|" + bundlesKey + "|" + ids;
    Double hit = memo.get(key);
    if (hit != null) return hit;
    Result shown = kitBest(calc, base, primary, rs, bundles, carriedOf(rs, bundles), sides, mi);
    double dps = shown == null ? 0 : shown.net;
    memo.put(key, dps);
    return dps;
}

static String bundlesKeyOf(List<Bundle> bundles) {
    List<String> parts = new ArrayList<>();
    for (Bundle bundle : bundles) {
        var part = new StringBuilder().append(bundle.style.ordinal()).append(':');
        for (Gear item : bundle.items) part.append(item.id).append(',');
        parts.add(part.toString());
    }
    sort(parts);
    return String.join(";", parts);
}

// The cross-style single-swap candidate pool for a kit search: the
// primary style's diff items PLUS the other carried styles' non-weapon
// pieces, deduped by id - the diff between the per-mob BiS sets IS the
// candidate list, so a generous budget can assemble the other style's
// FULL set, not just its weapon. The other styles' weapons are excluded
// because a weapon swap is a bundle, not a single.
static List<Gear> crossStylePool(Kit base, Style primary, Map<Style, Side> sides) {
    List<Gear> pool = new ArrayList<>(swapCandidates(base, sides.get(primary).bests));
    for (Style s : sides.keySet()) {
        if (s == primary) continue;
        for (Gear item : swapCandidates(base, sides.get(s).bests)) if (item.slot != WEAPON && pool.stream().noneMatch(i -> i.id == item.id)) pool.add(item);
    }
    return pool;
}

// Kit selection. A BIGGER bench is an EASIER problem (field insight
// 2026-07-17): the ceiling is each mob wearing its own winning free
// best, so first test that ideal - the union of every mob's winning
// diff vs the base; when it fits the budget, carry exactly that with
// NO search. Only a LIMITED budget ranks the diff items: greedy over
// singles (cost 1) and bundles (their slot cost) by HP-weighted
// marginal gain - "the most valuable swap item, then the 2nd" -
// with cost-0 bundles (the spec weapon doubling as the other style's
// weapon) fitting even a full bench.
KitAnswer chooseKit(Calc calc, Kit base, Style primary,
    Collection<Gear> singleCandidates, List<Bundle> bundleCandidates, Map<Style, Side> sides,
    List<Mob> mobs, int slots, Map<String, Double> memo, Gear... paid) {
    // The spec's own ammo and offhand ride in slots already paid for, so
    // any set may wear them and no swap pays for them twice.
    var kit = new KitAnswer();
    kit.base = base;
    for (int i = 1; i < paid.length; i++) if (paid[i] != null) kit.singles.add(paid[i]);
    int seeded = kit.singles.size();
    List<Gear> allNeeded = new ArrayList<>();
    double idealTotal = 0;
    for (int j = 0; j < mobs.size(); j++) {
        Style answer = answerFor(sides, j);
        if (answer == null) continue;
        Result winner = sides.get(answer).bests.get(j).get(0);
        idealTotal += worth(winner.net, kitWeight(mobs.get(j)), mobs.get(j));
        for (Gear item : winner.kit.items()) {
            Gear bi = base.get(item.slot);
            if ((bi == null || bi.id != item.id) && kit.singles.stream().noneMatch(i -> i.id == item.id)
                && allNeeded.stream().noneMatch(i -> i.id == item.id)) {
                allNeeded.add(item);
            }
        }
    }
    if (!allNeeded.isEmpty() && allNeeded.size() <= slots) {
        // The ideal fits: every mob wears its own best, exactly (the
        // coverage challenge in kitBest reproduces each winner).
        kit.singles.addAll(allNeeded);
        kit.total = idealTotal;
        return kit;
    }
    // DP-flavored greedy (field insight 2026-07-17): an inverted
    // relevance index (item -> the mobs whose free bests wear it) plus
    // the evalMobDps memo. Testing a single only re-evaluates its own
    // mobs; every other row's number carries forward unchanged, and
    // repeat tests across rounds are table lookups.
    int n = mobs.size();
    Map<Integer, Set<Integer>> mbi = new HashMap<>();
    List<Set<Integer>> rbm = new ArrayList<>();
    for (int j = 0; j < n; j++) {
        Set<Integer> relevant = new HashSet<>();
        for (Side styleSide : sides.values()) {
            List<Result> best = styleSide.bests.get(j);
            if (emptyBest(best)) continue;
            for (Gear item : best.get(0).kit.items()) {
                relevant.add(item.id);
                mbi.computeIfAbsent(item.id, k -> new HashSet<>()).add(j);
            }
        }
        rbm.add(relevant);
    }
    double[] hp = new double[n];
    for (int j = 0; j < n; j++) hp[j] = kitWeight(mobs.get(j));
    int used = 0;
    double[] mobDps = new double[n];
    double current = 0;
    String baseBundlesKey = bundlesKeyOf(kit.bundles);
    for (int j = 0; j < n; j++) {
        mobDps[j] = evalMobDps(calc, base, primary, kit.singles, kit.bundles, baseBundlesKey, sides, rbm.get(j), j, memo);
        current += worth(mobDps[j], hp[j], mobs.get(j));
    }
    EnumSet<Slot> idle = null;
    while (true) {
        Gear bestSingle = null;
        Bundle bb = null;
        double bestTotal = current, wish = current;
        int bc = 0;
        String bundlesKey = bundlesKeyOf(kit.bundles);
        for (Gear candidate : singleCandidates) {
            if (kit.singles.contains(candidate)) continue;
            Set<Integer> affected = mbi.get(candidate.id);
            if (affected == null || affected.isEmpty()) continue; // in nobody's free best - it can help no one
            kit.singles.add(candidate);
            double total = current;
            for (int j : affected) {
                total += worth(evalMobDps(calc, base, primary, kit.singles, kit.bundles,
                    bundlesKey, sides, rbm.get(j), j, memo), hp[j], mobs.get(j)) - worth(mobDps[j], hp[j], mobs.get(j));
            }
            kit.singles.remove(kit.singles.size() - 1);
            // What the best swap left out for room would add.
            if (used + 1 > slots) wish = max(wish, total);
            else if (total > bestTotal + EPS) {
                bestTotal = total;
                bestSingle = candidate;
                bb = null;
                bc = 1;
            }
        }
        for (Bundle candidate : bundleCandidates) {
            if (used + candidate.cost > slots || kit.bundles.contains(candidate)) continue;
            // A new bundle opens a style path for every mob.
            kit.bundles.add(candidate);
            String withKey = bundlesKeyOf(kit.bundles);
            double total = 0;
            for (int j = 0; j < n; j++) {
                total += worth(evalMobDps(calc, base, primary, kit.singles, kit.bundles,
                    withKey, sides, rbm.get(j), j, memo), hp[j], mobs.get(j));
            }
            kit.bundles.remove(kit.bundles.size() - 1);
            if (total > bestTotal + EPS) {
                bestTotal = total;
                bb = candidate;
                bestSingle = null;
                bc = candidate.cost;
            }
        }
        if (bestSingle == null && bb == null) {
            // WEAR IT, DON'T CARRY IT (field report 2026-11-25: a mage with
            // no magic boots was built on rogue boots, and the dragon boots
            // paid for a switch or fell off): where the base's piece adds
            // nothing to its own style, a piece another set needs is worn
            // there by every set and costs no switch. Priced over the whole
            // trip - the idle piece is left at the bank - and a carried piece
            // is credited the swap its freed seat lets in. One per slot;
            // never the weapon, nor the ammo (a blessing's worth is not in
            // the dps). A slot whose piece earns its place is never taken:
            // that would let a whole set turn into another style's armour.
            if (idle == null) {
                idle = EnumSet.complementOf(EnumSet.of(WEAPON, AMMO));
                List<Req> rq = sides.get(primary).rq;
                for (Gear worn : base.items()) {
                    for (int j = 0; j < n && idle.contains(worn.slot); j++) {
                        Result with = calcR(calc, rq.get(j), base), bare = calcR(calc, rq.get(j), withSlot(base, worn.slot, null));
                        if (with != null && with.net > (bare == null ? 0 : bare.net) + EPS) idle.remove(worn.slot);
                    }
                }
            }
            double room = current;
            Gear moved = null;
            for (Gear piece : singleCandidates) {
                int at = kit.singles.indexOf(piece);
                Kit worn = !idle.contains(piece.slot) || at >= 0 && at < seeded ? null : withSwap(base, piece);
                if (worn == null) continue;
                List<Gear> rest = new ArrayList<>(kit.singles);
                rest.remove(piece);
                var trial = new HashMap<String, Double>();
                double total = 0, credit = at < 0 ? 0 : wish - current;
                for (int j = 0; j < n; j++) total += worth(evalMobDps(calc, worn, primary, rest, kit.bundles, bundlesKey, sides, rbm.get(j), j, trial), hp[j], mobs.get(j));
                if (total + credit > room + EPS) {
                    room = total + credit;
                    bestTotal = total;
                    kit.base = worn;
                    moved = piece;
                    memo = trial;
                }
            }
            if (moved == null) break;
            base = kit.base;
            idle.remove(moved.slot);
            if (kit.singles.remove(moved)) used--;
        } else if (bestSingle != null) {
            kit.singles.add(bestSingle);
        } else kit.bundles.add(bb);
        used += bc;
        current = bestTotal;
        String appliedKey = bundlesKeyOf(kit.bundles);
        for (int j = 0; j < n; j++) mobDps[j] = evalMobDps(calc, base, primary, kit.singles, kit.bundles, appliedKey, sides, rbm.get(j), j, memo);
    }
    kit.total = current;
    return kit;
}

// The best worn combination for ONE mob: start from the base and
// greedily apply the single carried swap with the biggest gain until
// none helps (approximates set-bonus interactions without a subset
// explosion). A 2h swap clears the shield; a shield swap is skipped
// under a 2h weapon.
Kit bestWorn(Calc calc, Req req, Kit base, List<Gear> carried) {
    Kit worn = base;
    Result wr = calcR(calc, req, worn);
    double wd = wr == null ? 0 : wr.net;
    boolean improved = true;
    Set<Integer> applied = new HashSet<>();
    while (improved) {
        improved = false;
        Kit bn = null;
        double bd = wd;
        Integer bestId = null;
        for (Gear swap : carried) {
            if (applied.contains(swap.id)) continue;
            Kit trial = withSwap(worn, swap);
            if (trial == null) continue;
            Result r = calcR(calc, req, trial);
            double dps = r == null ? 0 : r.net;
            if (dps > bd + EPS) {
                bd = dps;
                bn = trial;
                bestId = swap.id;
            }
        }
        if (bn != null) {
            worn = bn;
            wd = bd;
            applied.add(bestId);
            improved = true;
        }
    }
    return worn;
}

// A copy with one slot changed (null empties it) and NO quiver ammo -
// the kit passes price every re-show from the slot contents alone.
static Kit withSlot(Kit base, Slot slot, Gear item) {
    return new Kit(base.with(slot, item).getGear());
}

static Kit withSwap(Kit base, Gear swap) {
    Slot slot = swap.slot;
    Gear weapon = base.weapon();
    if (slot == SHIELD && weapon != null && weapon.twoh) return null; // no shield under a 2h
    Kit out = withSlot(base, slot, swap);
    return slot == WEAPON && swap.twoh ? withSlot(out, SHIELD, null) : out;
}

// Pick the set that maximises the HP-WEIGHTED average dps across the
// roster (field decision 2026-07-17, superseding the plain mean): a
// 500-hp mob's needs outweigh a 50-hp mob's ten to one, because that is
// where the trip's time goes. A mob the set cannot damage contributes
// zero to every candidate regardless of its hp - so an unhittable big
// mob drops out of the decision naturally ("unless you can't hit it").
// Candidate pool = each mob's own best set; a compromise that is
// nobody's #1 is not considered (heuristic).
Kit chooseSharedLoadout(Calc calc, List<List<Result>> bests, List<Req> rq, double[] weights) {
    List<Kit> candidates = new ArrayList<>();
    for (List<Result> b : bests) if (!emptyBest(b)) candidates.add(b.get(0).kit);
    Kit best = null;
    double bs = Double.NEGATIVE_INFINITY;
    for (Kit kit : candidates) {
        double sum = 0;
        for (int j = 0; j < rq.size(); j++) {
            Result r = calcR(calc, rq.get(j), kit);
            sum += worth(r == null ? 0 : r.net, weights[j], rq.get(j).monster);
        }
        if (sum > bs + EPS) {
            bs = sum;
            best = kit;
        }
    }
    return best;
}

// Every style's plan, member requests and optimizes (pass A), the
// optimizes cached; null when superseded or stopped. A single mob
// runs it too, so its cards read their six optimizes back.
Map<Style, StyleWork> passA(List<Mob> mobs, Context ctx, long ticket) {
    int n = mobs.size();
    Map<Style, StyleWork> works = new EnumMap<>(Style.class);
    // PASS A (field fix 2026-07-17: the load-time wall was the 2x3xN
    // independent optimize() calls, not the kit search): build every
    // style's plan and requests up front, then ONE flat fan-out over
    // the pool - no per-style straggler waves, owned and game as
    // separate tasks. Each task owns its optimizer (its Calc
    // is stateful); distinct array slots + invokeAll's join publish.
    List<Callable<Object>> ot = new ArrayList<>();
    for (Style style : concreteValues()) {
        // Mob-independent plan - MUST mirror computeAllStyles (levels,
        // boost and labels depend on style + owned + real, not the mob).
        // The roster assumes the raid's own boost when EVERY mob is
        // inside the same raid (CoX overload+, ToA salts).
        Boost supplied = suppliedBoost(mobs.get(0));
        for (Mob mob : mobs) {
            if (suppliedBoost(mob) != supplied) {
                supplied = null;
                break;
            }
        }
        var w = new StyleWork(n);
        works.put(style, w);
        w.plan = stylePlan(ctx, style, supplied);
        for (Mob mob : mobs) {
            w.reqs.add(ownedRequestFor(ctx, mob, style, w.plan.levels, null));
            w.greqs.add(gameRequestFor(ctx, mob, style, w.plan.gameLevels, null));
        }
        for (int j = 0; j < n; j++) {
            int index = j;
            Mob mob = mobs.get(index);
            ot.add(() -> w.ownedArr[index] = optimizeCached(mob, style, false, ctx, w.reqs.get(index), ticket));
            ot.add(() -> w.gameArr[index] = optimizeCached(mob, style, true, ctx, w.greqs.get(index), ticket));
        }
    }
    return fanOut(ot, ticket) ? works : null;
}

// One flat fan-out over the roster pool; false when superseded or stopped.
boolean fanOut(List<Callable<Object>> tasks, long ticket) {
    try {
        // Check every future: a task that THROWS otherwise vanishes
        // silently, its array slot stays null, and the whole style
        // renders as "-" with no trace (field bug 2026-08-05: the
        // Sire roster's ranged and magic buttons dashed while every
        // member answered fine alone).
        for (Future<Object> f : rosterPool.invokeAll(tasks)) {
            try {
                f.get();
            } catch (ExecutionException e) { log.warn("roster task failed", e.getCause()); }
        }
    } catch (InterruptedException e) {
        // Cancellation of a superseded search is cooperative, via requestSeq
        // (checked immediately below) - not thread interruption. This runs on
        // our own daemon optimizer worker, interrupted only when the executor
        // is shut down on plugin stop, so just abandon the computation.
        return false;
    }
    return requestSeq.get() == ticket;
}

// Each member's sweep under a defensive mode, every style at once on the
// pool (ISS-01M64GNB852CBYVVWE29A9HJK4, Andrew 2026-10-29: "Mode picks
// feed the kit"): applyMode's pick replaces the member's best before the
// kit is built, and its verdict waits for the card's trade.
boolean sweep(List<Mob> mobs, Context ctx, long ticket, Map<Style, StyleWork> works) {
    List<Callable<Object>> st = new ArrayList<>();
    for (StyleWork w : works.values()) {
        for (int j = 0; j < mobs.size(); j++) {
            int index = j;
            List<Result> ob = w.ownedArr[j];
            if (ob == null || ob.isEmpty()) continue;
            st.add(() -> {
                w.trades[index] = applyMode(ctx, w.reqs.get(index), ob, mobs.get(index), ticket, new Optimizer());
                return w.picks[index] = ob.get(0);
            });
        }
    }
    return fanOut(st, ticket);
}

// A group's cards. Under Balanced or Tanky they are built twice
// (ISS-01M64GNB852CBYVVWE29A9HJK4): Max DPS first, each mode card's trade
// reads against it, as a single search's reads its own max-DPS set. Pass
// A's optimizes are cache hits the second time.
List<Map<Style, Pick>> computeStyleAcross(List<Mob> mobs, Context ctx, long ticket) {
    List<Map<Style, Pick>> max = ctx.mode == MAX_DPS ? null : styleAcross(mobs, ctx, ticket, null);
    return ctx.mode != MAX_DPS && max == null ? null : styleAcross(mobs, ctx, ticket, max);
}

// Per style: optimise each mob independently, choose ONE shared owned
// set and ONE shared game set by average dps, then rebuild every mob's
// Pick around the shared sets (that mob's own dps/incoming/spec).
// With max (the group's Max DPS cards) the mode's sweep feeds the kit
// and each member re-wears by the mode; without it under a mode this IS
// that Max DPS answer, and skips the swap strips nobody sees. Returns
// null if the request was superseded mid-compute.
List<Map<Style, Pick>> styleAcross(List<Mob> mobs, Context ctx, long ticket,
    List<Map<Style, Pick>> max) {
    int n = mobs.size();
    List<Map<Style, Pick>> pm = new ArrayList<>();
    for (int j = 0; j < n; j++) pm.add(new EnumMap<>(Style.class));
    var calc = new Calc();
    // Per-style state the cross-style kit passes reuse after the loop -
    // one pass for the Yours side, one for the BiS side.
    Map<Style, Side> ownedSides = new EnumMap<>(Style.class);
    Map<Style, Side> gameSides = new EnumMap<>(Style.class);
    Map<Style, StyleWork> works = passA(mobs, ctx, ticket);
    if (works == null || max != null && !sweep(mobs, ctx, ticket, works)) return null;
    // Each side's free bests, every style together: a style's shared kit
    // answers to the members fought with it (styleUseWeights).
    Map<Style, List<List<Result>>> obs = new EnumMap<>(Style.class);
    Map<Style, List<List<Result>>> gbs = new EnumMap<>(Style.class);
    for (Style style : concreteValues()) {
        StyleWork w = works.get(style);
        List<List<Result>> ob2 = new ArrayList<>();
        List<List<Result>> gb2 = new ArrayList<>();
        for (int j = 0; j < n; j++) {
            ob2.add(w.ownedArr[j] == null ? new ArrayList<>() : w.ownedArr[j]);
            gb2.add(w.gameArr[j] == null ? new ArrayList<>() : w.gameArr[j]);
        }
        obs.put(style, ob2);
        gbs.put(style, gb2);
    }
    for (Style style : concreteValues()) {
        StyleWork w = works.get(style);
        List<Req> reqs = w.reqs;
        List<Req> greqs = w.greqs;
        List<List<Result>> ob2 = obs.get(style);
        List<List<Result>> gb2 = gbs.get(style);
        Side ownedSide = sharedSideFor(calc, ctx, mobs, reqs, ob2, ctx.eff,
            styleUseWeights(mobs, style, obs));
        Side gs = sharedSideFor(calc, ctx, mobs, greqs, gb2, null, styleUseWeights(mobs, style, gbs));
        Kit sharedOwned = ownedSide.shared;
        Kit sg = gs.shared;
        Spec[] specs = ownedSide.specOptions.isEmpty() ? new Spec[n] : ownedSide.specOptions.get(0);
        Spec[] gameSpecs = gs.specOptions.isEmpty() ? new Spec[n] : gs.specOptions.get(0);
        // The INVENTORY budget counts every carried item INCLUDING the
        // spec weapon (field decision 2026-07-17, reversing same-day:
        // Inventory 0 = strictly one worn set, NO spec recommended).
        // Swaps are chosen greedily by HP-weighted marginal gain; each
        // mob then WEARS its best combination of base + carried swaps.
        // The bench reserves slots for the PRESUMPTIVE (top-ranked)
        // spec; the kit pass re-prices each option it actually seats.
        Gear[] carriedSlots = carriedSpecOf(specs, sharedOwned);
        Gear[] gameSlots = carriedSpecOf(gameSpecs, sg);
        int bfs = max(0, ctx.maxSwaps - slotsOf(carriedSlots));
        List<Gear> swaps = sharedOwned == null ? List.of()
            : chooseSwaps(calc, sharedOwned, reqs, ownedSide.weights, ob2, bfs);
        w.specs = specs;
        w.gameSpecs = gameSpecs;
        if (sharedOwned != null) ownedSides.put(style, ownedSide);
        if (sg != null) gameSides.put(style, gs);
        if (sharedOwned != null && !swaps.isEmpty()) {
            // Re-show each mob wearing its best base+swaps combination;
            // when the carried kit can fully assemble the mob's own
            // free best, show THAT exactly (big bench = easy problem).
            for (int j = 0; j < n; j++) {
                Kit worn = bestWorn(calc, reqs.get(j), sharedOwned, swaps);
                ownedSide.shown[j] = better(calcR(calc, reqs.get(j), worn),
                    coverableBest(ob2.get(j), sharedOwned, swaps));
            }
        }
        // The trip PLAN for this style: the union of what the mobs
        // actually wear across the roster - the inventory view shows
        // plan-minus-worn, so displaced pieces no mob uses drop out.
        var plan = new LinkedHashMap<Integer, Gear>();
        for (Result shown : ownedSide.shown) if (shown != null) pack(plan, shown.kit.items());
        pack(plan, Arrays.asList(carriedSlots[1], carriedSlots[2]));
        for (int j = 0; j < n; j++) {
            Mob mob = mobs.get(j);
            // The single-mob post-passes the roster shown sets never got
            // (field reports 2026-08-09): the Dizana's quiver relocation,
            // and the mandatory-recoil swap (a Zulrah roster recommended
            // sets with no recoil gear).
            Result os = postPass(ctx, reqs.get(j), ownedSide.shown[j]);
            Result gameShown = postPass(ctx, greqs.get(j), gs.shown[j]);
            // calculate() returns null vs an immune mob (the TD shield
            // phases) - an honest empty list, never a null element the
            // card would trip over.
            List<Result> ol = new ArrayList<>();
            if (os != null) ol.add(os);
            Spec spec = specs[j];
            Spec gameSpec = gameSpecs[j];
            Taken incoming = inc(mob, sharedOwned, ctx, style);
            Taken gameIncoming = inc(mob, sg, ctx, style);
            Kit worn = os == null ? sharedOwned : os.kit;
            List<Gear> bench = sharedOwned == null ? List.of() : inventoryFor(plan.values(), carriedSlots[0], worn);
            List<Gear> gameBench = gameSlots[0] == null ? List.of() : gameSlots[2] == null ? singletonList(gameSlots[0])
                : Arrays.asList(gameSlots[0], gameSlots[2]);
            Pick sr = verified(new Pick(ol, gameShown, spec, gameSpec,
                w.plan.label, w.plan.gameLabel, incoming, gameIncoming, bench, gameBench, true, true),
                ctx, reqs.get(j), greqs.get(j));
            pm.get(j).put(style, sr);
        }
    }
    // THE CROSS-STYLE KIT (field decision 2026-07-17): bench slots may
    // carry ANOTHER style's weapon, so one carried kit can answer a
    // style-immune phase (TD shields) with a genuine style switch. Yours
    // only: BiS is each style's free game-wide best, never a swap kit
    // (ISS-01M60YKX8YAMV6QQX3XCYGJDBF, Andrew 2026-10-28: "Free BiS per style").
    KitView ov = ctx.maxSwaps >= 1 && ownedSides.size() >= 2 ? kitPass(calc, mobs, ctx, ticket, ownedSides, max != null) : null;
    if (requestSeq.get() != ticket) return null;
    if (ov != null) {
        // Merge the kit views over the phase-1 tabs: each side that has
        // a kit replaces its half of every Pick; a style the kit
        // cannot reach shows nothing on that side (no set you cannot
        // assemble mid-trip). The other side's fields carry over.
        for (int j = 0; j < n; j++) {
            for (Style s : Style.values()) {
                Pick old = pm.get(j).get(s);
                if (old == null) continue;
                StyleWork w = works.get(s);
                // A side with a kit but no answer for this style keeps the
                // PRE-KIT shared per-style answer instead of blanking (field
                // bug 2026-08-05: the Sire roster dashed ranged and magic
                // while every mob answered them alone); only the kit-specific
                // carried spec drops. BiS keeps its pre-kit answer whole.
                Half oh = kitHalf(ov, ownedSides, s, j, mobs.get(j), ctx);
                boolean oka = oh != null;
                List<Result> ol = oka ? new ArrayList<>(List.of(oh.r)) : old.owned;
                // The single-mob post-passes on whichever shown set won
                // (base-shared or kit-backed): quiver relocation and the
                // mandatory-recoil swap - the kit's shownByMob sets bypass
                // the earlier per-mob pass (field reports 2026-08-09).
                Req own = ownedSides.get(s) == null ? null : ownedSides.get(s).rq.get(j);
                Req game = gameSides.get(s) == null ? null : gameSides.get(s).rq.get(j);
                if (ol != null && !ol.isEmpty() && own != null) {
                    ol = new ArrayList<>(ol);
                    ol.set(0, postPass(ctx, own, ol.get(0)));
                }
                // Yours is kit-backed when the kit just answered this style.
                pm.get(j).put(s, verified(new Pick(ol, old.overall, oka ? oh.spec : null,
                    w.gameSpecs[j], oka ? w.plan.label : old.boostLabel, old.gbl, oka ? oh.incoming : old.incoming,
                    old.gameIncoming, oka ? oh.bench : old.bench, old.gameBench, oka, true), ctx, own, game));
            }
        }
    }
    if (max == null && ctx.mode != MAX_DPS) return pm;
    for (int j = 0; max != null && j < n; j++) {
        for (Style s : concreteValues()) {
            Pick sr = pm.get(j).get(s);
            Pick b = max.get(j).get(s);
            if (sr != null && !sr.owned.isEmpty() && b != null && !b.owned.isEmpty()) modeCard(calc, ctx, mobs.get(j), s, works.get(s), j, sr, b);
        }
    }
    // The group's swaps: one strip per style, on every member's card,
    // built from what the cards wear after the kit merge.
    for (var entry : ownedSides.entrySet()) {
        Map<Slot, Ladder> group = groupLadderFor(ctx, entry.getValue(), mobs, pm, entry.getKey());
        for (int j = 0; j < n; j++) {
            Pick sr = pm.get(j).get(entry.getKey());
            if (sr != null) sr.ladder = group;
        }
    }
    return pm;
}

// A group card under the defensive mode (ISS-01M64GNB852CBYVVWE29A9HJK4):
// the member wears its mode-best combination of what the trip carries for
// it (unless its sweep had no damage to rank by), then its trade reads
// against its card in the group's Max DPS answer b - kept Max DPS, with
// the sweep's reason, when the set is the same.
void modeCard(Calc calc, Context ctx, Mob mob, Style s, StyleWork w, int j,
    Pick sr, Pick b) {
    Req req = w.reqs.get(j);
    ModeTrade sweep = w.trades[j];
    Result shown = sr.owned.get(0);
    if (sweep != null && (sweep.reason == null || NO_SAFER.equals(sweep.reason))) {
        Result worn = modeWear(calc, ctx, req, mob, shown, sr.bench, w.picks[j]);
        if (worn != shown) {
            worn = postPass(ctx, req, worn);
            sr.bench = rebench(sr.bench, shown.kit, worn.kit);
            sr.owned.set(0, worn);
            sr.incoming = inc(mob, worn.kit, ctx, s);
            verified(sr, ctx, req, w.greqs.get(j));
            shown = worn;
        }
    }
    Result base = b.owned.get(0);
    double bd = b.incoming == null ? 0 : b.incoming.tot;
    sr.modeTrade = shown.kit.ids().equals(base.kit.ids())
        ? new ModeTrade(ctx.mode, 0, 0, sweep != null && sweep.reason != null ? sweep.reason : "no safer set carried")
        : new ModeTrade(ctx.mode, (int) round((1 - shown.dps / base.dps) * 100),
            bd <= 0 || sr.incoming == null ? 0 : (int) round((1 - sr.incoming.tot / bd) * 100), null);
}

// The member's mode-best combination of the shown set and what it
// carries: bestWorn's greedy wear ranked by the mode (compareRungs), or
// its own sweep pick when the shown set and the carried items cover it
// and it ranks higher. Shown itself when nothing ranks higher.
Result modeWear(Calc calc, Context ctx, Req req, Mob mob,
    Result shown, List<Gear> carried, Result pick) {
    Result worn = shown;
    Step wr = rungOf(ctx, mob, req.style, worn);
    Set<Integer> applied = new HashSet<>();
    while (true) {
        Result next = null;
        Gear step = null;
        Step nr = wr;
        for (Gear swap : carried) {
            Kit trial = applied.contains(swap.id) ? null : withSwap(worn.kit, swap);
            Result r = trial == null ? null : calcR(calc, req, trial);
            Step rr = r == null ? null : rungOf(ctx, mob, req.style, r);
            if (rr != null && compareRungs(ctx.mode, rr, nr) > 0) {
                next = r;
                step = swap;
                nr = rr;
            }
        }
        if (next == null) break;
        worn = next;
        wr = nr;
        applied.add(step.id);
    }
    Result cover = pick == null ? null : coverableBest(singletonList(pick), shown.kit, carried);
    return cover != null && compareRungs(ctx.mode, rungOf(ctx, mob, req.style, cover), wr) > 0 ? cover : worn;
}

// The bench after a re-wear: what was worn or carried, minus the new
// set (a carried spec weapon stays first).
static List<Gear> rebench(List<Gear> bench, Kit was, Kit now) {
    var all = new LinkedHashMap<Integer, Gear>();
    pack(all, bench);
    pack(all, was.items());
    return inventoryFor(all.values(), null, now);
}

// One style's roster state: pass A's plan and member requests and the
// fanned-out optimize answers (one array slot per task), then the
// shared-spec picks the kit merge reads back, and under a defensive mode
// each member's sweep verdict and pick.
static class StyleWork {
    StylePlan plan;
    final List<Req> reqs = new ArrayList<>();
    final List<Req> greqs = new ArrayList<>();
    final List<Result>[] ownedArr;
    final List<Result>[] gameArr;
    Spec[] specs;
    Spec[] gameSpecs;
    final ModeTrade[] trades;
    final Result[] picks;

    StyleWork(int n) {
        ownedArr = new List[n];
        gameArr = new List[n];
        trades = new ModeTrade[n];
        picks = new Result[n];
    }
}

// One side's shared answer for a style (Yours or BiS): the member
// requests and free bests, the shared set, each mob's result on it (null
// where calculate() has nothing - the TD shield phases) and the ranked
// shared-spec options - the kit pass's per-style input.
@RequiredArgsConstructor
static class Side {
    final List<Req> rq;
    final List<List<Result>> bests;
    // Each member's say in this style's kit (styleUseWeights).
    final double[] weights;
    Kit shared;
    Result[] shown;
    List<Spec[]> specOptions = List.of();
}

// The side's shared set re-shown per mob, with its shared spec and the
// Lightbearer arbitration on top. owned == null is the BiS side.
Side sharedSideFor(Calc calc, Context ctx, List<Mob> mobs,
    List<Req> rq, List<List<Result>> bests, Owned owned, double[] weights) {
    var side = new Side(rq, bests, weights);
    side.shared = chooseSharedLoadout(calc, bests, rq, weights);
    side.shown = shownAcross(calc, rq, side.shared);
    if (ctx.maxSwaps >= 1 && ctx.p.specWeapon) {
        // The spec weapon is PART of the carried set (field decision
        // 2026-07-17): with zero swaps a roster brings ONE spec weapon,
        // so the pick is shared - weighted like the worn set - and
        // only its per-mob numbers flip. Swapping per mob is M-4
        // swap-budget territory.
        side.specOptions = chooseSharedSpec(ctx, mobs, rq, side.shown, owned, weights);
        adoptLightbearer(calc, ctx, mobs, rq, owned, side);
    }
    return side;
}

// Each mob's result on the shared set (all null without one).
Result[] shownAcross(Calc calc, List<Req> rq, Kit shared) {
    Result[] shown = new Result[rq.size()];
    for (int j = 0; shared != null && j < shown.length; j++) shown[j] = calcR(calc, rq.get(j), shared);
    return shown;
}

// ROSTER LIGHTBEARER ARBITRATION (field report 2026-08-08: a Nex
// group recommended Ring of shadows over the Lightbearer): the
// shared ring falls out of raw-stat set construction, which the
// stat-less Lightbearer can never win - but doubled regen scales
// the whole trip's spec value. Price the trip both ways (HP-
// weighted shared-set dps + top shared-spec value) and adopt the
// variant on a strict win - the single-mob arbitration's argmax,
// at the shared-set altitude.
void adoptLightbearer(Calc calc, Context ctx, List<Mob> mobs,
    List<Req> rq, Owned owned, Side side) {
    Kit variant = lightbearerVariant(ctx.dataset, side.shared, rq, owned);
    if (variant == null) return;
    Result[] shown = shownAcross(calc, rq, variant);
    double bt = topSpecScore(side.specOptions, side.weights, side.shown, mobs);
    double lt = 0;
    for (int j = 0; j < shown.length; j++) {
        double weight = side.weights[j];
        if (shown[j] != null) lt += worth(shown[j].net, weight, mobs.get(j));
        if (side.shown[j] != null) bt += worth(side.shown[j].net, weight, mobs.get(j));
    }
    List<Spec[]> options = chooseSharedSpec(ctx, mobs, rq, shown, owned, side.weights);
    lt += topSpecScore(options, side.weights, shown, mobs);
    if (lt > bt + EPS) {
        side.shared = variant;
        side.shown = shown;
        side.specOptions = options;
    }
}

// Every non-null item into the plan, once each.
static void pack(Map<Integer, Gear> plan, Collection<Gear> items) {
    for (Gear item : items) if (item != null) plan.putIfAbsent(item.id, item);
}

// The style whose free best answers mob j with the most dps (the
// earlier on ties), or null when no style has an answer.
static Style answerFor(Map<Style, Side> sides, int j) {
    Style answer = null;
    Result top = null;
    for (var entry : sides.entrySet()) {
        List<Result> best = entry.getValue().bests.get(j);
        if (!emptyBest(best) && (top == null || best.get(0).net > top.net)) {
            top = best.get(0);
            answer = entry.getKey();
        }
    }
    return answer;
}

// One primary base's kit contest: the kit, the kept spec option with
// its carried [weapon, ammo, offhand], and the score the primaries are
// ranked on.
@AllArgsConstructor
static class Primary {
    final Style style;
    final KitAnswer kit;
    final Spec[] specs;
    final Gear[] carried;
    final double score;
}

// The carried spec weapon's pick for mob j on this side's OWN sets, from
// the side's ranked options: the kit's kept option was priced on the
// primary style's sets, so a card another style answers reads its own
// (ISS-01M5PKSQBAP823XNC13QBW8830: with the magic primary's dagger option
// priced for the Core alone, Ba-Ba's melee card lost the Wardens'
// dagger). Null when no option carries it or it adds nothing here.
// One side's kit answer for a style on one mob (the merge above); null when the kit has none.
@AllArgsConstructor
static class Half {
    final Result r;
    public final Spec spec;
    public final Taken incoming;
    public final List<Gear> bench;
}

Half kitHalf(KitView v, Map<Style, Side> sides, Style s, int j, Mob mob, Context ctx) {
    Result r = v != null && v.styles.contains(s) ? v.shownByMob.get(j).get(s) : null;
    if (r == null) return null;
    r = r.withPurchaseCost(unownedValue(r.kit, ctx.eff));
    Spec sp = v.specs != null ? v.specs[j] : null;
    return new Half(r, sp != null ? sp : pickFor(sides.get(s), j, v.specC), inc(mob, r.kit, ctx, s),
        inventoryFor(v.plan.values(), v.specC, r.kit));
}

static Spec pickFor(Side side, int j, Gear carried) {
    if (side == null || carried == null) return null;
    for (Spec[] option : side.specOptions) {
        for (Spec pick : option) if (pick != null && pick.weapon.id == carried.id) return option[j];
    }
    return null;
}

// One side's kit view, ready to merge over the phase-1 tabs.
@AllArgsConstructor
static class KitView {
    final Set<Style> styles;
    final Gear specC;
    // The kept spec picks, or null when the swaps outbid the spec.
    final Spec[] specs;
    final List<Map<Style, Result>> shownByMob;
    final LinkedHashMap<Integer, Gear> plan;
}

// The cross-style kit pass for ONE side (Yours or BiS): unify neutral
// ammo, try each style as the primary base, let the SPEC COMPETE for
// its slot against the swaps (field fix 2026-07-17: a spec weapon must
// not lock the budget when a cross-style weapon would answer an immune
// phase), pick the winner by HP-weighted total plus the spec's damage
// value, and compute every (mob, style) answer plus the trip plan.
// Returns null only when superseded mid-compute.
KitView kitPass(Calc calc, List<Mob> mobs,
    Context ctx, long ticket, Map<Style, Side> sides, boolean defensive) {
    int n = mobs.size();
    // SLOT UNIFICATION (field insight 2026-07-18: a tribrid answer
    // should not pay one carried slot per near-identical variant):
    // per style and slot, the roster's most-worn item absorbs any
    // per-mob variant whose dps cost is under 0.5%. The per-mob bests
    // converge onto shared pieces, the diffs shrink, and the
    // significant breakpoints arrive with far fewer items - the
    // mage/tribrid answers assemble early instead of fragmenting.
    // Under a defensive mode a variant must not raise the member's
    // damage taken either (protect()'s rule), or the sweep's pick
    // would unify away before the kit sees it (ISS-01M64GNB852CBYVVWE29A9HJK4).
    for (var e : sides.entrySet()) {
        Side us = e.getValue();
        List<Req> unifyReqs = us.rq;
        for (Slot slot : Slot.values()) {
            Map<Integer, Integer> counts = new HashMap<>();
            Map<Integer, Gear> ibi = new HashMap<>();
            for (List<Result> best : us.bests) {
                if (emptyBest(best)) continue;
                Gear item = best.get(0).kit.get(slot);
                if (item != null) {
                    counts.merge(item.id, 1, Integer::sum);
                    ibi.put(item.id, item);
                }
            }
            if (counts.size() < 2) continue;
            int ci = max(counts.entrySet(), Map.Entry.comparingByValue()).getKey();
            Gear canonical = ibi.get(ci);
            for (int j = 0; j < n; j++) {
                List<Result> best = us.bests.get(j);
                if (emptyBest(best)) continue;
                Gear worn = best.get(0).kit.get(slot);
                if (worn == null || worn.id == ci) continue;
                // Slot legality (field report 2026-08-15 x2, the Eclipse
                // Moon's scythe+defender: THIS was the birthplace) - a
                // 2h canonical evicts the shield, and a shield canonical
                // cannot join a 2h wearer.
                Kit ul2 = best.get(0).kit;
                Gear uw = ul2.weapon();
                if (slot == SHIELD && uw != null && uw.twoh) continue;
                ul2 = withSlot(ul2, slot, canonical);
                if (slot == WEAPON && canonical.twoh) ul2 = withSlot(ul2, SHIELD, null);
                Result unified = calcR(calc, unifyReqs.get(j), ul2);
                if (unified != null && unified.net >= best.get(0).net * 0.995 && (!defensive
                    || inc(mobs.get(j), ul2, ctx, e.getKey()).tot
                        <= inc(mobs.get(j), best.get(0).kit, ctx, e.getKey()).tot + EPS)) best.set(0, unified);
            }
        }
    }
    // A quiver never costs a swap slot (field fix 2026-07-17): the
    // ammo slot does nothing for melee, so every ammo-NEUTRAL answer
    // wears the ammo the mob's caring answer rolls with (the ranged
    // bolts ride in the melee set), and the shared bases follow suit.
    // Only the style that ANSWERS a mob (its best dps) sets the ammo
    // (field report 2026-10-20: the magic card wore bolts over a blessing
    // at Barrows, where ranged answered nobody).
    Gear rosterAmmo = null;
    Gear[] nb = new Gear[n];
    for (int j = 0; j < n; j++) {
        Style answer = answerFor(sides, j);
        Result top = answer == null ? null : sides.get(answer).bests.get(j).get(0);
        Gear ammo = top == null ? null : top.kit.get(AMMO);
        if (ammo == null) continue;
        Result without = calcR(calc, sides.get(answer).rq.get(j), withSlot(top.kit, AMMO, null));
        if (without == null || without.net < top.net - EPS) {
            nb[j] = ammo;
            rosterAmmo = rosterAmmo == null ? ammo : rosterAmmo;
        }
    }
    for (int j = 0; j < n; j++) {
        Gear needed = nb[j] != null ? nb[j] : rosterAmmo;
        if (needed == null) continue;
        for (Style s : sides.keySet()) {
            List<Result> best = sides.get(s).bests.get(j);
            if (emptyBest(best)) continue;
            Result r = best.get(0);
            Gear ammo = r.kit.get(AMMO);
            if (ammo != null && ammo.id == needed.id) continue;
            Result unified = calcR(calc, sides.get(s).rq.get(j), withSlot(r.kit, AMMO, needed));
            if (unified != null && unified.net >= r.net - EPS) best.set(0, unified);
        }
    }
    if (rosterAmmo != null) {
        for (Side ammoSide : sides.values()) {
            Kit b = ammoSide.shared;
            Gear ammo = b.get(AMMO);
            if (ammo != null && ammo.id == rosterAmmo.id) continue;
            Kit ub = withSlot(b, AMMO, rosterAmmo);
            boolean neutral = true;
            List<Req> rq = ammoSide.rq;
            for (int j = 0; j < n && neutral; j++) {
                Result before = calcR(calc, rq.get(j), b);
                Result after = calcR(calc, rq.get(j), ub);
                neutral = (after == null ? 0 : after.net) >= (before == null ? 0 : before.net) - EPS;
            }
            if (neutral) ammoSide.shared = ub;
        }
    }
    // The primaries are independent once the ammo pass has settled the
    // shared state - fan them out (each task owns its calculator; the
    // kit search is the second half of the raid load-time wall).
    List<Style> primaries = new ArrayList<>(sides.keySet());
    List<Callable<Primary>> pt = new ArrayList<>();
    List<Spec[]> tripOptions = tripSpecOptions(sides, mobs);
    for (Style primary : primaries) {
        pt.add(() -> {
            if (requestSeq.get() != ticket) return null;
            var lc = new Calc();
            Kit base = sides.get(primary).shared;
            List<Gear> singlePool = crossStylePool(base, primary, sides);
            List<Spec[]> specOptions = tripOptions;
            // One memo per primary base, shared across the spec-compete
            // evaluations - keys carry the bundle set, so options with
            // different spec weapons never collide.
            Map<String, Double> memo = new HashMap<>();
            // THE SPEC COMPETES FOR ITS SLOT: build the kit both ways -
            // spec carried (one slot fewer for swaps) and spec dropped -
            // and let the spec's damage value argue for its seat. The
            // value is the expected spec damage once per kill, in the
            // same HP-weighted currency as the kit total. The options
            // arrive ranked by trip value; the FIRST that pays for its
            // seat is kept - a vetoed argmax winner falls through to
            // the runner-up rather than costing the roster its spec
            // entirely (regression 2026-08-08).
            KitAnswer kitFree = chooseKit(lc, base, primary, singlePool,
                bundleCandidates(primary, base, null, sides), sides, mobs, ctx.maxSwaps, memo);
            KitAnswer kit = kitFree;
            Spec[] ks = null;
            Gear[] kept = new Gear[3];
            double score = kitFree.total;
            // A pinned spec is seated unconditionally - the player's
            // explicit choice overrides the seat economics, so it always
            // shows (even adding ~0.00, field report 2026-08-09).
            boolean specPinned = restrictSpec(ctx, primary, mobs.get(0)) != null;
            for (Spec[] option : specOptions) {
                Gear[] slots = carriedSpecOf(option, base);
                int ss = slotsOf(slots);
                KitAnswer kitSpec = ss == 0 ? kitFree : chooseKit(lc, base, primary, singlePool,
                        bundleCandidates(primary, base, slots[0], sides), sides, mobs, max(0, ctx.maxSwaps - ss), memo, slots);
                // The seat: the kill is shorter by the spec's damage (its
                // expected damage once per kill, as a share of the hp); the
                // score: by its honest gain. Both in worth's currency, a
                // spec-only member (the Warden's Core) at its spec weight.
                double specTotal = kitSpec.total;
                double tv = 0;
                List<Gear> carriedSpec = carriedOf(kitSpec);
                for (int j = 0; j < n; j++) {
                    if (option[j] == null) continue;
                    Result shown = kitBest(lc, kitSpec.base, primary, kitSpec.singles, kitSpec.bundles, carriedSpec, sides, j);
                    if (shown != null && shown.net > 0) {
                        Mob mob = mobs.get(j);
                        double w = specWeight(mob);
                        double was = worth(shown.net, w, mob);
                        specTotal += worth(shown.net * (1 + option[j].expectedDamage / max(1, mob.hitpoints)), w, mob) - was;
                        tv += worth(shown.net + option[j].gain, w, mob) - was;
                    }
                }
                if (specPinned || specTotal >= kitFree.total) {
                    kit = kitSpec;
                    ks = option;
                    kept = slots;
                    // The PRIMARY contest scores what the card SHOWS -
                    // kit total plus the kept spec's honest gain
                    // value - not the damage-blind seat currency (field
                    // report 2026-08-09: the Muspah roster's magic
                    // primary outbid a spec-kept ranged primary by 0.3%
                    // of kit total while ignoring an elder maul worth
                    // 20x that in drain value, and the BiS card lost
                    // its spec entirely).
                    score = kitSpec.total + tv;
                    break;
                }
            }
            return new Primary(primary, kit, ks, kept, score);
        });
    }
    Primary winner = null;
    try {
        for (Future<Primary> future : rosterPool.invokeAll(pt)) {
            Primary outcome;
            try {
                outcome = future.get();
            } catch (ExecutionException e) {
                continue; // one primary failed - the others still answer
            }
            if (outcome != null && (winner == null || outcome.score > winner.score + EPS)) winner = outcome; // null = superseded mid-task
        }
    } catch (InterruptedException e) {
        // Cancellation of a superseded search is cooperative, via requestSeq
        // (checked immediately below) - not thread interruption. This runs on
        // our own daemon optimizer worker, interrupted only when the executor
        // is shut down on plugin stop, so just abandon the computation.
        return null;
    }
    if (requestSeq.get() != ticket) return null;
    if (winner == null) return null; // unreachable with >= 2 shared styles; be safe
    Kit base = winner.kit.base;
    List<Gear> carried = carriedOf(winner.kit);
    // Every (mob, style) answer, and the trip PLAN: the union of each
    // mob's best worn set. The primary wears the base, a bundled style
    // wears its weapon into the base armor, and ANY style whose free
    // best the kit can fully assemble shows it exactly.
    List<Map<Style, Result>> shownByMob = new ArrayList<>();
    var plan = new LinkedHashMap<Integer, Gear>();
    for (int j = 0; j < n; j++) {
        Map<Style, Result> shown = new EnumMap<>(Style.class);
        Result mb = null;
        for (Style s : sides.keySet()) {
            Result result = shownFor(calc, base, winner.style, winner.kit.singles, winner.kit.bundles, carried, sides, j, s);
            if (result != null) {
                shown.put(s, result);
                mb = better(mb, result);
            }
        }
        shownByMob.add(shown);
        if (mb != null) pack(plan, mb.kit.items());
    }
    pack(plan, Arrays.asList(winner.carried[1], winner.carried[2]));
    return new KitView(EnumSet.copyOf(sides.keySet()), winner.carried[0], winner.specs, shownByMob, plan);
}

static List<Gear> carriedOf(KitAnswer kit) { return carriedOf(kit.singles, kit.bundles); }

// Everything a kit carries, once each: the singles, then the bundles' pieces.
static List<Gear> carriedOf(List<Gear> singles, List<Bundle> bundles) {
    List<Gear> carried = new ArrayList<>(singles);
    for (Bundle bundle : bundles) {
        for (Gear item : bundle.items) if (carried.stream().noneMatch(i -> i.id == item.id)) carried.add(item);
    }
    return carried;
}

// Optimise ONE shared set per style across a roster of mobs. Single-mob
// rosters take the exact bestPerStyle path (wrapped as a 1-mob answer);
// multi-mob rosters choose the shared set by average dps and deliver a
// per-mob display bundle. Parameters mirror bestPerStyle (result-level
// params shared across the roster; exclusions, sims, pins, the pinned
// spell and the pinned spec are per member, keyed by profileId - the
// spec seats the FIRST member's).
public void bestPerStyleAcross( List<Mob> mobs,
    Levels rl, Levels boostedLevels, Prayers pu,
    Profile requirements, Owned owned, int collectionFingerprint,
    ComputeParams p, Map<Style, Set<Integer>> ebs, Set<Integer> di,
    Map<Integer, Map<Style, Set<Integer>>> excludedByMob, Map<Integer, Set<Integer>> dreamsByMob,
    Map<Integer, Map<Style, Map<Slot, Integer>>> pinsByMob,
    Map<Integer, Spell> spellOf, Map<Integer, Integer> specOf, Set<Integer> poi,
    Consumer<RosterResult> callback) {
    if (mobs == null || mobs.isEmpty()) return;
    Context ctx = buildContext(rl, boostedLevels, pu,
        requirements, owned, collectionFingerprint, p, ebs, di, pinsByMob, spellOf, specOf, poi);
    ctx.excludedByMob = excludedByMob == null ? Map.of() : excludedByMob;
    ctx.dreamsByMob = dreamsByMob == null ? Map.of() : dreamsByMob;
    if (mobs.size() == 1) {
        // The single-mob fast path, the member's own exclusions and sims
        // layered per mob by the context - one request, same semantics.
        bestPerStyle(mobs.get(0), ctx, map -> callback.accept(new RosterResult(mobs, singletonList(map), "", "")));
        return;
    }
    List<Mob> roster = new ArrayList<>(mobs);
    submit(ticket -> {
        List<Map<Style, Pick>> pm = computeStyleAcross(roster, ctx, ticket);
        if (pm == null) return null; // superseded mid-flight
        GroupBook book = groupBook(roster, pm, ctx);
        if (book.recompute) {
            // One book for the whole raid: every magic set recomputed
            // under it, Death Charge off when that book is not Arceuus.
            // A +Mob group is one kit per trip: its melee and ranged sets
            // keep Arceuus and Death Charge (ISS-01M6B3RN6784EAJ1KXC3A72N6X).
            ComputeParams locked = p.copy();
            locked.spellbookLock = book.book;
            if (!"arceuus".equals(book.book) && p.raid) locked.deathCharge = 0;
            Context again = buildContext(rl, boostedLevels, pu, requirements, owned,
                collectionFingerprint, locked, ebs, di, pinsByMob, spellOf, specOf, poi);
            again.excludedByMob = ctx.excludedByMob;
            again.dreamsByMob = ctx.dreamsByMob;
            pm = computeStyleAcross(roster, again, ticket);
        }
        return new RosterResult(roster, pm, book.book, book.reason);
    }, () -> new RosterResult(roster, new ArrayList<>(nCopies(roster.size(), Map.<Style, Pick>of())), "", ""),
        "roster compute failed for {}", roster.get(0).name, callback);
}

// The per-style cache key: the query key minus per-style state, plus
// this style and the pins/exclusions/pinned-spell that shape ITS answer.
static String styleKey(String bk, Style style, Context ctx, Mob mob) {
    return bk + "|" + style.name() + "|" + excludedFor(ctx, style, mob).hashCode() + "|" + pinKey(ctx, style, mob);
}

static String joinAssumes(String prayer, String boost) {
    if (prayer == null || prayer.isEmpty()) return boost;
    return boost == null ? prayer : prayer + " + " + boost;
}

// Package-private: SpecPoisonTest pins the spec tie-break.
@AllArgsConstructor
static class Spec {
    public final Special spec;
    final Gear weapon;
    final double expectedDamage;
    // The DPS this spec ADDS to the kill over just attacking - the
    // win-over-replacement value the card shows and the ranking key.
    final double gain;
    // Non-null when the spec needs its own ammo carried (a dark bow
    // next to a chargebow base needs arrows - an extra slot).
    final Gear ammo;
    // The offhand brought for the switch - a one-handed spec weapon
    // off a two-handed main (field report 2026-09-26). An extra slot.
    public final Gear offhand;
    // This pick WITH its best offhand and the numbers that follow;
    // null when none applies. The bare pick is what ranks.
    final Spec upgraded;
}

// The pick the inventory can seat: the offhand rides only when the
// weapon, its ammo and the offhand all have a slot.
static Spec seat(Spec pick, int slots) {
    return pick != null && pick.upgraded != null && slots >= (pick.ammo == null ? 2 : 3) ? pick.upgraded : pick;
}

// The strongest special-attack weapon for this style, evaluated by
// swapping it into the base set (shield dropped for two-handers, ammo
// re-picked for compatibility) and applying the spec's verified roll
// modifiers. With an ownership ledger, only owned weapons/ammo count
// (requirement #7/#8); with null, everything standard counts - the
// game-best spec.
// One shared spec weapon for the whole roster: candidates are each
// mob's free pick, RANKED by HP-weighted value added (a mob a candidate
// cannot roll against contributes zero). The kit seat check walks this
// ranking and keeps the strongest option that pays for its carried slot
// - the argmax winner alone can be vetoed at the seat (a drain-heavy
// pick whose value the damage-priced seat cannot see), and dropping the
// spec entirely loses to carrying the runner-up (regression 2026-08-08:
// the DWH outbid the dagger trip-wide, failed its seat, and the roster
// carried no spec at all). Each entry is one candidate's per-mob
// SpecPicks (null where it cannot spec); empty list = no candidate has
// positive trip value.
List<Spec[]> chooseSharedSpec(Context ctx, List<Mob> mobs,
    List<Req> rq, Result[] shown, Owned owned, double[] weights) {
    int n = mobs.size();
    var candidates = new LinkedHashSet<Integer>();
    // A pinned spec weapon (serving this style) is the ONLY candidate:
    // the player's explicit choice, priced across the trip like any
    // other but never contested by the free picks.
    Set<Integer> specPin = restrictSpec(ctx, rq.get(0).style, mobs.get(0));
    if (specPin != null) {
        candidates.addAll(specPin);
    } else {
        for (int j = 0; j < n; j++) {
            Spec free = bestSpec(ctx.dataset, rq.get(j), shown[j], owned, null, false);
            if (free != null && free.weapon != null) candidates.add(free.weapon.id);
        }
    }
    if (candidates.isEmpty()) return List.of();
    List<double[]> scores = new ArrayList<>();
    List<Spec[]> pc = new ArrayList<>();
    for (Integer id : candidates) {
        Spec[] bare = new Spec[n];
        for (int j = 0; j < n; j++) bare[j] = bestSpec(ctx.dataset, rq.get(j), shown[j], owned, singleton(id), specPin != null);
        // The switch WITH its offhand is its own option, ranked beside
        // the bare weapon: the seat check keeps whichever pays for its
        // slots. A pinned weapon is the player's explicit choice - it
        // stays an option even at zero trip value, so the card can show
        // it (with an honest ~0.00) instead of silently dropping it.
        for (int pass = 0; pass < 2; pass++) {
            Spec[] pm = new Spec[n];
            boolean differs = false;
            for (int j = 0; j < n; j++) {
                pm[j] = pass == 0 ? bare[j] : seat(bare[j], ctx.maxSwaps);
                differs |= pm[j] != bare[j];
            }
            double score = tripValue(pm, weights);
            if ((pass == 0 || differs) && (score > EPS || specPin != null)) {
                scores.add(new double[]{score, pc.size()});
                pc.add(pm);
            }
        }
    }
    scores.sort((a, b) -> Double.compare(b[0], a[0]));
    List<Spec[]> ranked = new ArrayList<>(scores.size());
    for (double[] row : scores) ranked.add(pc.get((int) row[1]));
    return ranked;
}

// The shared set with a Lightbearer in the ring slot, or null when the
// roster arbitration cannot apply: no shared set, already a Lightbearer,
// a ring pinned or a risk budget on any mob (the shared risk package is
// not re-priced here - conservative skip), or the ring unavailable
// (unowned and unsimmed, excluded, requirements). owned == null is the
// game-best side: everything standard is available.
static Kit lightbearerVariant(Tables dataset, Kit shared, List<Req> rq, Owned owned) {
    if (shared == null) return null;
    for (Req req : rq) if (req.pinnedFor(RING) != null || req.risky()) return null;
    return lightbearerSwap(dataset, shared, rq, owned);
}

// The shared Lightbearer machinery: find the ring, prove it available
// under every request (excluded/requirements/owned-or-dreamed), and wear
// it into the set - null when the swap cannot apply, or when the set would
// break a request's rules: every caller adds this ring after the search
// that checked them (ISS-01M674YPVT5GFVSAT2PAK8RXS1, field report 2026-10-28:
// "gives gear that is greater than the maximum 2m"). Callers layer their
// own pin/risk policy on top (the roster skips risk conservatively; the
// single-mob arbitration prices it).
static Kit lightbearerSwap(Tables dataset, Kit shared, List<Req> rq, Owned owned) {
    Gear worn = shared.get(RING);
    if (worn != null && worn.norm.contains("lightbearer")) return null;
    Gear ll = null;
    for (Gear item : dataset.items(RING)) {
        if (item.norm.equals("lightbearer") && item.standardGear) {
            ll = item;
            break;
        }
    }
    if (ll == null) return null;
    boolean dreamed = false;
    for (Req req : rq) {
        // The set's rules stand: the ring may be the item a task asked for.
        if (req.isExcluded(ll.id) || !req.rp.canEquip(ll.requirements)
            || req.setRules != null && !req.setRules.holds(shared.with(RING, ll))) return null;
        dreamed |= req.isDream(ll.id);
    }
    if (owned != null && !owned.owns(ll.id) && !dreamed) return null;
    return shared.with(RING, ll);
}

// The trip time the top-ranked shared-spec option saves on these shown sets.
static double topSpecScore(List<Spec[]> options, double[] weights, Result[] shown, List<Mob> mobs) {
    return options.isEmpty() ? 0 : tripValue(options.get(0), weights, shown, mobs);
}

// The trip time a spec option saves (worth's currency): each member's
// kill with the spec's gain on top of its shown set's net dps.
static double tripValue(Spec[] picks, double[] weights, Result[] shown, List<Mob> mobs) {
    double score = 0;
    for (int j = 0; j < weights.length; j++) if (picks[j] != null && shown[j] != null) score += worth(shown[j].net + picks[j].gain, weights[j], mobs.get(j)) - worth(shown[j].net, weights[j], mobs.get(j));
    return score;
}

// Weighted trip value of one shared-spec option (null = no spec there):
// a style side weighs by styleUseWeights, the cross-style kit by hpWeights.
static double tripValue(Spec[] picks, double[] weights) {
    double score = 0;
    for (int j = 0; j < weights.length; j++) if (picks[j] != null) score += picks[j].gain * weights[j];
    return score;
}

// owned == null is the game-best side: everything standard counts.
static boolean available(Owned owned, Req request, int id) {
    return owned == null || owned.owns(id) || request.isDream(id);
}

// The spec's expected damage per use at the Multi card's stack.
static double specDamage(Special spec, Result base, Req request) {
    return spec.expectedDamage(base, request.monster, request.getLevels())
        * spec.multiFactor(request.multiStack);
}

// The carried slots a shared-spec option costs: [weapon, ammo,
// offhand], all null when the base already wears the spec weapon (it rides free). A
// dark bow next to a chargebow base needs its arrows carried too - the
// spec spends TWO slots when the base quiver cannot feed it (field
// spec 2026-07-18).
static Gear[] carriedSpecOf(Spec[] specs, Kit shared) {
    for (Spec pick : specs) {
        if (pick != null && pick.weapon != null && shared != null && (shared.weapon() == null
                || shared.weapon().id != pick.weapon.id)) {
            return new Gear[]{pick.weapon, unworn(pick.ammo, shared), unworn(pick.offhand, shared)};
        }
    }
    return new Gear[3];
}

// A spec's ammo or offhand costs a slot only when the base does not
// wear it already (field report 2026-11-25: the dagger's dragon defender
// was charged a switch on top of the melee set's own).
static Gear unworn(Gear item, Kit base) {
    return item == null || base.ids().contains(item.id) ? null : item;
}

// The bench slots those carried pieces spend.
static int slotsOf(Gear... slots) {
    int spent = 0;
    for (Gear slot : slots) if (slot != null) spent++;
    return spent;
}

// restrictTo non-null: only these weapon ids are scanned - the roster
// path uses it to evaluate ONE shared spec weapon per mob.
// The Lightbearer never survives the ring slot's raw-stat cut (its
// stat line is empty), but its doubled spec regen can beat the best
// dps ring ON THE TOTAL - set dps + spec dps-added - at fights with
// real spec value (roadmap's "compare the two totals"; field report
// 2026-08-08: "it can be really impactful in fights with big spec
// utility"). Deterministic post-arbitration: both candidates fully
// priced, the argmax wins, the beam is never touched. On a win the
// results list is updated in place so the card shows the ring that
// earned its slot. Rosters run the same argmax at the shared-set
// altitude (lightbearerVariant, field report 2026-08-08 #2).
Spec arbitrateLightbearer( Tables dataset, Req request, List<Result> results,
    Owned owned, Set<Integer> rt) {
    Spec spec = bestSpec(dataset, request, results.isEmpty() ? null : results.get(0), owned, rt, rt != null);
    if (spec == null) return null; // no spec value in play - dps ring stands
    Result base = results.get(0);
    if (request.pinnedFor(RING) != null) return spec;
    Kit vl = lightbearerSwap(dataset, base.kit, singletonList(request), owned);
    if (vl == null) return spec;
    Guard risk = Guard.of(dataset, request);
    if (risk != null && risk.vetoes(vl, null)) return spec;
    Result variant = new Calc().calculate(request, vl);
    if (variant == null) return spec;
    Spec variantSpec = bestSpec(dataset, request, variant, owned, rt, rt != null);
    if (variantSpec == null) return spec;
    double bt = base.net + spec.gain;
    double variantTotal = variant.net + variantSpec.gain;
    if (variantTotal > bt + EPS) {
        results.set(0, variant);
        return variantSpec;
    }
    return spec;
}

// main: the worn set's result the spec swaps into (null = nothing to
// spec from). keepZero: keep a restricted (user-PINNED) weapon even
// when it adds ~0 dps, so the pin always displays with an honest
// number instead of silently vanishing (field report 2026-08-09: a
// pinned Tonalztics showed nothing on a set it did not help).
Spec bestSpec( Tables dataset, Req request, Result main, Owned owned,
    Set<Integer> rt, boolean keepZero) {
    if (main == null) return null;
    Mob monster = request.monster;
    var calculator = new Calc();
    Spec best = null;
    // Request-level risk constants, hoisted out of the weapon scan (they
    // were rebuilt - floor Kit + a HashSet - per candidate weapon).
    Guard risk = Guard.of(dataset, request);
    // A Lightbearer in the set doubles special-energy regen (10%/15s vs
    // 10%/30s), so more specs fit the kill - detected by ring name, no id.
    Gear ring = main.kit.get(RING);
    boolean ll = ring != null && ring.norm.contains("lightbearer");
    // Spec weapons are weapons by definition (SpecialAttack.match rejects
    // every other slot), so only the weapon partition needs scanning.
    // A group's spec stipulation (the Wardens' dragon dagger: nothing
    // breaks into the next phase faster - Andrew 2026-09-10) narrows the
    // pool to that family whenever one is at hand; otherwise the free pick.
    String family = specStipulation(monster);
    boolean stipulated = family != null && dataset.items(WEAPON).stream()
        .anyMatch(i -> i.norm.contains(family) && available(owned, request, i.id));
    for (Gear item : dataset.items(WEAPON)) {
        if (rt != null && !rt.contains(item.id) || stipulated && !item.norm.contains(family)) continue;
        if (!eligible(dataset, request, item)
            // Sims are pretend-owned EVERYWHERE, including here: the
            // worn-set machinery honoured dreams but the spec pool
            // checked raw ownership only, so a simmed spec weapon
            // could never compete (field report 2026-08-06: simmed
            // Burning claws vs Barrows still recommended the owned
            // abyssal dagger).
            || !available(owned, request, item.id)) {
            continue;
        }
        // ANY style's spec competes (field request: the spec swap is its
        // own weapon switch - magic set + chally is a real play).
        Special spec = Special.match(item);
        if (spec == null) continue;

        // In a wilderness low-risk set the carried spec weapon competes
        // for kept slots like everything else - the whole package (worn
        // set + this weapon) must stay within the total risk budget.
        if (risk != null && risk.vetoes(main.kit, item)) continue;
        Gear[] ao = new Gear[1];
        Kit kit = specLoadout(dataset, main.kit, item, owned, request, ao);
        if (kit == null) continue;
        // A spec fires under ITS OWN style, so a style the monster is
        // immune to bars the spec outright. At sea that is the melee
        // ban (field-verified, Andrew 2026-08-31: "ranged spec weapons
        // work but not mele"); on land it bars e.g. a chally spec at a
        // melee-immune mob the cross-style rule used to let through.
        if (isImmune( monster, spec.style, kit, null)) continue;
        // A cross-style spec rolls under ITS OWN style's math - the
        // assume-best-prayer model carries all three books' factors,
        // matching the real play of flicking (e.g.) Piety for the spec.
        Req br = spec.style == request.style ? request : request.withStyle(spec.style);
        Result base = calculator.calculate(br, kit);
        if (base == null || base.maxHit <= 0) continue;
        double expected = specDamage(spec, base, request);
        // Rank by the DPS the spec ADDS over just attacking - marginal
        // (every spec fired gives up a main-hand hit), regen-aware over the
        // fight, and drain-inclusive for every style (field direction
        // 2026-07-19). A spec that adds nothing loses to carrying no slot.
        double added = sda(calculator, spec, base, expected, request, main, ll);
        if (added <= 1e-4 && !keepZero) continue;
        double ba = best == null ? Double.NEGATIVE_INFINITY : best.gain;
        // Ties (identical stats across poison tiers) prefer the higher
        // tier - the venom is free spec damage the model does not price.
        if (best == null || added > ba + EPS || (added > ba - EPS && item.poisonTier() > best.weapon.poisonTier())) {
            Spec up = null;
            if (kit.get(SHIELD) == null && !item.twoh && !request.risky()) {
                for (Gear shield : dataset.items(SHIELD)) {
                    Stats b = shield.bonuses;
                    if (max(max(b.strength, b.rangedStrength), b.magicDamage) <= 0
                        || !eligible(dataset, request, shield) || !available(owned, request, shield.id)) {
                        continue;
                    }
                    Result with = calculator.calculate(br, withSlot(kit, SHIELD, shield));
                    double damage = with == null ? 0 : specDamage(spec, with, request);
                    if (damage > (up == null ? expected : up.expectedDamage) + EPS) {
                        up = new Spec(spec, item, damage, sda(calculator, spec, with,
                            damage, request, main, ll), ao[0], shield, null);
                    }
                }
            }
            best = new Spec(spec, item, expected, added, ao[0], null, up);
        }
    }
    return best;
}

// Defence-drain specs (DWH/BGS/elder maul) are worth more than their
// hit: a landed drain raises the main set's DPS for the REST of the
// kill. Valued as land-chance x dps-gain-at-drained-defence x expected
// remaining fight (monster hp / current dps) - which is exactly why
// drains shine on high-HP, high-defence targets and are pointless on
// throwaway mobs.
// The DPS this spec ADDS to the kill over just attacking with the main
// set - its win-over-replacement value, the ranking key and the number
// the card shows (field direction 2026-07-19). Three ingredients:
// <ul>
// <li><b>Marginal.</b> Every spec fired gives up a main-hand attack, so
//     the per-use win is {@code specDamage - replacedAuto}, never the raw
//     spec damage.</li>
// <li><b>Regen-aware over the fight.</b> The opening 100% bar
//     ({@code 100/cost} uses) amortises across the kill length, on top of
//     the sustained regen-fed rate (10%/30s, doubled by a Lightbearer) -
//     a longer kill fits more specs.</li>
// <li><b>Drain, for every style.</b> A landed defence-drain lowers the
//     Defence LEVEL, which ranged and magic roll against too, not only
//     melee (v0.3.1 valued the drain for melee main-hands only). The
//     player fishes for the land with the specs the energy budget
//     allows - P(landed) over the attempts, charged the EXPECTED specs
//     spent (fishing stops on the land) - so a Lightbearer's doubled
//     regen buys real drain probability where the budget limits
//     fishing (field report 2026-08-08).</li>
// </ul>
// A weapon is used the better of the two ways (damage or drain), so the
// value is their max, not their sum - a small undercount for a spec that
// genuinely does both at once (BGS), accepted for v1.
// The spec energy available per kill at SUSTAINED pace (field
// direction 2026-08-08: "sustained is more realistic for 99% of
// outings" - a 50-200 mob grind is regen-bound, so the opening bar
// amortises to nothing and specs per kill go fractional): regen
// (10%/30s, doubled by a Lightbearer) over the kill, plus - with
// Death Charge assumed - one 15% refund per cast window, scaled down
// when kills come faster than the window (the refund needs a killing
// blow in it). Yama's rite of vile transference upgrades the spell to
// refund from TWO kills per cast, an effective 30s window (level 2).
// The old burst frame (every kill opens on a full 100% bar) is
// roadmapped as a POH-pool mode. Package-private: the deterministic
// unit under DeathChargeTest.
static double specEnergyOverKill(double ts, boolean ll, int dcl, boolean freshBar) {
    double regenPerSec = ll ? 10.0 / 15.0 : 10.0 / 30.0;
    double window = dcl >= 2 ? 30.0 : 60.0;
    // A one-off fight opens on a full bar (fight-length design, 2026-10-18).
    return (freshBar ? 100.0 : 0.0) + regenPerSec * ts + (dcl > 0
            ? 15.0 * ts / max(window, ts) : 0.0);
}

double sda( Calc calculator, Special spec, Result specBase, double expected,
    Req request, Result mr, boolean ll) {
    Mob monster = request.monster;
    double md = mr.net;
    if (md <= 0.01) return 0;
    double ts = min(600, max(0.6, monster.hitpoints / md));
    double replacedAuto = mr.eh + md * spec.extraTicks(specBase) * 0.6;
    double specCycle = max(0.6, specBase.attackSpeed * 0.6);

    // How many specs fire per kill at SUSTAINED pace: the regen-bound
    // budget, fractional across kills (0.5 = a spec every other kill),
    // but never more than the fight has time for - so a mob that dies
    // in one hit gets no spec value, and a long fight fits more. The
    // burst frame's floor() was an artifact of pricing one kill from a
    // full bar; sustained throughput is a rate, not a count.
    double energyOverKill = specEnergyOverKill(ts, ll, request.deathCharge, startsWithFullBar(monster));
    double usesByEnergy = energyOverKill / max(1, spec.energyCost);
    double ubt = floor(ts / specCycle);
    double uses = max(0, min(usesByEnergy, ubt));

    // DAMAGE use: each spec fired wins its damage over the main-hand hit it
    // replaces, amortised across the kill.
    double marginal = max(0, expected - replacedAuto);
    double damageDps = uses * marginal / ts;

    // DRAIN use: a landed drain lifts the whole set's dps for the rest of
    // the fight - for EVERY style, since the drop is to the Defence LEVEL
    // (v0.3.1 valued this for melee main-hands only). The player FISHES
    // for the land with the specs the energy budget allows - P(landed)
    // = 1 - (1-p)^attempts, each attempt charging its replaced auto
    // (v1 priced exactly one attempt, which made drain value blind to
    // spec regen - the whole reason a Lightbearer rides DWH fights;
    // field report 2026-08-08). Attempts stop once a land is likely:
    // ~1/p tries, never more than the budget.
    double dd = 0;
    if (spec.drainsDefence() && ubt >= 1) {
        int drained = spec.drainedDefence(monster, expected);
        // Per-boss defence floors (competitor audit 2026-08-08, from
        // the official calc): drain stops at the floor - a DWH at Nex
        // buys 10 levels, at Verzik/Vardorvis nothing at all. Without
        // the clamp the fishing model overvalues drain specs there.
        drained = max(drained, DefenceFloors.floorFor(monster));
        if (drained < monster.defence) {
            Result after = calculator.calculate( request.withMonster(monster.withDefence(drained)), mr.kit);
            if (after != null && after.net > md) {
                double p = max(0.01, spec.landChance(specBase));
                // Fractional attempts are the sustained regime: 0.5
                // attempts per kill = fishing lands on half the kills
                // it is tried across.
                double attempts = min(uses, ceil(1.0 / p));
                double landed = 1 - pow(1 - p, attempts);
                // Fishing stops on the land, so the cost is the EXPECTED
                // specs spent - (1-(1-p)^n)/p, the truncated geometric mean
                // - not the full attempt cap (which overcharges exactly
                // when the land comes early).
                double spent = landed / p;
                dd = landed * (after.net - md) - spent * replacedAuto / ts;
            }
        }
    }
    return max(damageDps, dd);
}

// The base set with the spec weapon swapped in, or null if unusable.
// owned == null -> any standard ammo may be picked (game-best spec).
Kit specLoadout(Tables dataset, Kit baseSet, Gear weapon, Owned owned, Req request,
    Gear[] ao) {
    Kit out = withSwap(baseSet, weapon);
    if (!compatible(out.get(AMMO), weapon)) {
        Gear replacement = null;
        for (Gear ammo : dataset.items(AMMO)) {
            if (ammo.standardGear && !dataset.isVariant(ammo.id) && !request.isExcluded(ammo.id)
                && (owned == null || owned.owns(ammo.id)) && compatible(ammo, weapon) && (replacement == null
                    || ammo.bonuses.rangedStrength > replacement.bonuses.rangedStrength)) {
                replacement = ammo;
            }
        }
        if (replacement == null && !compatible(null, weapon)) return null; // needs ammo that is not available
        if (replacement != null) ao[0] = replacement;
        out = withSlot(out, AMMO, replacement);
    }
    return out;
}

// The per-style assumption bundle: your levels/boost/prayer label and
// the game-ceiling versions. Shared by the single-mob and roster paths
// (they MUST agree - levels and labels depend on style + owned + real,
// never the mob).
@AllArgsConstructor
static class StylePlan {
    final Levels levels;
    final String label;
    final Levels gameLevels;
    final String gameLabel;
}

// Decorate a request with the user's prayer pick: NONE = prayerless,
// a named tier = that tier's factors for this style (detect otherwise).
static Req withPrayerPick(Req r,
    Context ctx, Style style, Levels levels, Prayers unl) {
    String pick = ctx.prays.get(style);
    if (pick == null) return r;
    return r.withPrayers("NONE".equals(pick) ? NONE : forPick(style, pick, bestAvailable(levels, unl)));
}

// The user's boost pick for this style (assume-chip picker), or null
// for detect; "NONE" maps to the unboosted profile.
static Boost boostPickFor(Context ctx, Style style) {
    String pick = ctx.boostPicks.get(style);
    if (pick == null) return null;
    try {
        return Boost.valueOf(pick);
    } catch (IllegalArgumentException bad) { return null; }
}

// The assumed-prayer label part: the user's pick (null part when
// prayerless), or detect's best-available tier.
static String prayerLabelFor(Context ctx, Style style, Levels levels, Prayers unl) {
    String pick = ctx.prays.get(style);
    if (pick == null) return bestAvailable(levels, unl).nameFor(style);
    return "NONE".equals(pick) ? null : pick;
}

static StylePlan stylePlan(Context ctx, Style style, Boost supplied) {
    Boost userBoost = boostPickFor(ctx, style);
    Boost boost = userBoost != null ? userBoost : supplied != null ? supplied
        // A risk-capped trip (kept slots >= 0) dies to a player: the
        // Wilderness or a PvP world - the page only constrains there.
        : BoostSelector.bestFor(style, ctx.eff, ctx.p.f2pOnly, ctx.p.maxTr >= 0);
    Levels levels = ctx.real.boosted(boost, ctx.boostedLevels).max(ctx.boostedLevels);
    String label = joinAssumes(prayerLabelFor(ctx, style, levels, ctx.unl), boost == Boost.NONE ? null : boost.toString());
    // The ceiling assumes the best prayers/boost in the GAME, not just
    // what this player has unlocked or owns.
    Boost gameBoost = userBoost != null ? userBoost : supplied != null ? supplied
        : BoostSelector.ceilingFor(style, ctx.p.f2pOnly);
    Levels gameLevels = ctx.real.boosted(gameBoost, ctx.boostedLevels).max(ctx.boostedLevels);
    String gameLabel = joinAssumes(prayerLabelFor(ctx, style, gameLevels, ctx.p.f2pOnly ? F2P : ALL),
        gameBoost == Boost.NONE ? null : gameBoost.toString());
    return new StylePlan(levels, label, gameLevels, gameLabel);
}

// A multi tool's weapon pin and spell.
static class ToolPick {
    Map<Slot, Integer> pins = Map.of();
    Map<Slot, Integer> gamePins = Map.of();
    Spell spell;
}

// The best-OWNED request for one mob at one style - shared verbatim by
// the single-mob and roster paths (they MUST agree). Pins shape YOUR
// set only; a pinned autocast spell forces the magic search around it;
// a multi tool (nullable) brings its own weapon and spell over the
// mob's other pins (field report 2026-12-03: the task bracelet left
// the Multi card).
Req ownedRequestFor(Context ctx, Mob mob,
    Style style, Levels sl, ToolPick tool) {
    Map<Slot, Integer> pins = pinsFor(ctx, style, mob);
    if (tool != null) {
        var kept = new EnumMap<Slot, Integer>(Slot.class);
        kept.putAll(pins);
        kept.remove(WEAPON);
        kept.putAll(tool.pins);
        pins = kept;
    }
    Req r = request(ctx, mob, style, sl, ctx.unl, ctx.requirements,
        ctx.p.upgradeBudgetGp > 0 ? CandidateMode.OWNED_OR_BUDGET : CandidateMode.OWNED_ONLY,
        3, max(0, ctx.p.upgradeBudgetGp)) .withDreamItems(withForcedRequired(ctx, mob, style, dreamsFor(ctx, mob)))
        .withPinnedItems(pins)
        .withWaivers(ctx.p.kourendElite ? Set.of(KOUREND) : Set.of());
    r = withPrayerPick(r, ctx, style, sl, ctx.unl);
    if (tool != null) r = r.withMultiStack(ctx.p.multiStack);
    Spell spell = tool != null && tool.spell != null ? tool.spell : spellFor(ctx, mob);
    if (style == MAGIC && spell != null) r = r.withSpell(spell);
    return r;
}

// Required slayer gear you own none of (ISS-01M5JJ0Z4M988DR0M0ZGJHD139,
// Andrew 2026-10-22: "we should pin/require those by default and show
// them as necessary even when the player doesn't own those items"): the
// first acceptable item you can equip rides as if owned for this
// request, so the card wears it - marked not owned - instead of the
// requirement quietly lapsing. Soft rules and a pinned slot never force.
Set<Integer> withForcedRequired(Context ctx, Mob mob, Style style, Set<Integer> dreams) {
    Map<Slot, Integer> pins = pinsFor(ctx, style, mob);
    Set<Integer> out = null;
    for (RequiredGear.Rule rule : rulesFor(mob, ctx.p.kourendElite ? Set.of(KOUREND) : Set.of())) {
        if (rule.soft || pins.containsKey(rule.slot)) continue;
        Set<Integer> ids = rule.ids(ctx.dataset);
        if (ids.stream().anyMatch(id -> ctx.eff.owns(id) || dreams.contains(id))) continue;
        for (int id : ids) {
            Gear item = ctx.dataset.getGear(id);
            if (item != null && ctx.requirements.canEquip(item.requirements)) {
                if (out == null) out = new HashSet<>(dreams);
                out.add(id);
                break;
            }
        }
    }
    return out == null ? dreams : out;
}

// The game-ceiling request: every obtainable item you can actually
// equip, no pins - so Yours and BiS differ by OWNERSHIP alone, which is
// the gap the comparison is meant to isolate.
// <p>This gated on RequirementProfile.MAXED until 2026-08-27. The intent
// was a pure gear gap, but it introduced a second difference between the
// two sides and, on a low-level account, named gear the player cannot
// wear: Obor's BiS came back a rune scimitar at 10 Attack, a DPS that can
// never occur, since reaching 40 Attack changes the number.
Req gameRequestFor(Context ctx, Mob mob,
    Style style, Levels gameLevels, ToolPick tool) {
    // The max cape options (ISS-01M5T53FBMHVMJTDPS5ZW4WS50, Andrew
    // 2026-10-25: "any maxxed player or anyone simming as max should always
    // see max cape options instead of the alternative" ... "the yours view
    // could be based on what you have, the BIS should show the max cape"):
    // a simmed max cape waives every combo, owned half or not; a maxed or
    // simmed ceiling drops the base capes the combos tie with.
    Profile req = ctx.requirements.withAllQuests();
    if (ctx.p.simMaxCape) req = req.waiving(ids(data, id -> true));
    Req r = request(ctx, mob, style, gameLevels, ALL, req, CandidateMode.ALL_STANDARD, 1, 0)
        // The ceiling drinks a super antifire and casts with sunfire runes:
        // its shield slot is for dps (Andrew 2026-10-19: best aligns with
        // the highest-dps option).
        .withAntifirePotion(true).withSunfireRunes(true)
        // The true ceiling ignores your exclusions - they shape Yours and
        // the swaps strip (Andrew 2026-10-22: "BiS ignores exclusions").
        .withExcludedItems(wearable(data, req) ? bases(data) : Set.of())
        // The ceiling is a finished account: no Karuulm boots needed.
        .withWaivers(Set.of(KOUREND));
    if (tool != null) {
        r = r.withPinnedItems(tool.gamePins).withMultiStack(ctx.p.multiStack);
        if (tool.spell != null) r = r.withSpell(tool.spell);
    }
    return withPrayerPick(r, ctx, style, gameLevels, ctx.p.f2pOnly ? F2P : ALL);
}

// The request both the owned and the game-best sides start from: the
// mob, style and levels, the best prayers at those levels and unl
// (the spell auto-picked, untradeables counted, budgetGp = the total
// upgrade spend OWNED_OR_BUDGET allows) and the query-wide settings.
Req request(Context ctx, Mob mob, Style style,
    Levels levels, Prayers unl, Profile requirements, CandidateMode mode, int limit, int budgetGp) {
    return new Req(mob, style, levels, bestAvailable(levels, unl),
        null, budgetGp, mode, true, ctx.p.onTask, ctx.eff, requirements, limit)
        .withExcludedItems(excludedFor(ctx, style, mob)) .withSpellbookLock(ctx.lock)
        .withMaxTr(ctx.p.maxTr).withRiskBudgetGp(ctx.riskBudget)
        .withAntifirePotion(ctx.p.antifirePotion).withAfire(ctx.p.afire).withNoProtect(ctx.p.noProtect)
        .withSunfireRunes(ctx.p.sunfireRunes) .withDeathCharge(ctx.p.deathCharge)
        .withWild(ctx.p.wild) .withProtectOnlyItems(ctx.protectOnly).withSetRules(ctx.p.setRules);
}

Tables f2pView() {
    Tables view = f2pData;
    if (view == null) {
        view = data.freeToPlayView();
        f2pData = view;
    }
    return view;
}

// Drop all cached results - account or profile switched. The optimize
// cache goes too: its key carries no quest or diary state.
public void clearCache() {
    synchronized (cache) { cache.clear(); }
    synchronized (optimizeCache) { optimizeCache.clear(); }
}

public void shutdown() {
    worker.shutdownNow();
    rosterPool.shutdownNow();
    clearCache();
}
}
