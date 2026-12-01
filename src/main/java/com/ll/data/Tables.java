// Derived from guccifurs/best-dps (BSD-2-Clause, Copyright (c) 2026, Noid) - see licenses/best-dps-LICENSE.
package com.ll.data;

import java.util.*;
import java.util.stream.Collectors;

import lombok.Getter;
import java.util.regex.Pattern;
import com.google.gson.JsonObject;

@Getter
public class Tables {
public List<Gear> gearItems;
public List<Mob> monsters;
public List<Spell> spells;
Map<Integer, Gear> gearById;
Map<Integer, Integer> toBase;
// Corpus partitioned by equip slot, corpus order preserved - so slot
// scans (every optimizer pool build) skip the other ~5k rows.
Map<Slot, List<Gear>> gearBySlot;

Tables( List<Gear> gearItems, List<Mob> monsters, List<Spell> spells,
    Map<Integer, Gear> gearById, Map<Integer, Integer> toBase) {
    this.gearItems = Collections.unmodifiableList(gearItems);
    this.monsters = Collections.unmodifiableList(monsters);
    this.spells = Collections.unmodifiableList(spells);
    this.gearById = Collections.unmodifiableMap(gearById);
    this.toBase = Collections.unmodifiableMap(toBase);
    var bySlot = new EnumMap<Slot, List<Gear>>(Slot.class);
    for (Slot slot : Slot.values()) {
        bySlot.put(slot, Collections.unmodifiableList(this.gearItems.stream()
            .filter(item -> item.slot == slot).collect(Collectors.toList())));
    }
    this.gearBySlot = Collections.unmodifiableMap(bySlot);
}

// A view of this dataset containing only free-to-play gear and standard-
// spellbook spells (monsters unchanged) - drives the non-members filter.
// Ancient/Arceuus books are members-only wholesale; the F2P card was
// recommending Arceuus Dark Demonbane (audit A3.5/A1.2). Members spells
// WITHIN the standard book still pass - a finer F2P spell table can
// tighten that later.
public Tables freeToPlayView() {
    var free = gearItems.stream().filter(g -> !g.members).collect(Collectors.toList());
    Map<Integer, Gear> byId = new HashMap<>();
    free.forEach(g -> byId.put(g.id, g));
    return new Tables(free, monsters, spells.stream()
        .filter(spell -> "standard".equalsIgnoreCase(spell.spellbook)).collect(Collectors.toList()), byId, toBase);
}

// True for ornament/locked/degraded variants of a base item with the
// same stats - never suggested; the base version stands in for them.
public boolean isVariant(int itemId) { return toBase.containsKey(itemId); }

// Owned quantities with every variant also credited to its base item,
// so an owned "Abyssal whip (or)" satisfies an "Abyssal whip" pick.
static final Pattern CHARGE = Pattern.compile("\\(*i?\\d+\\)*");

// The result cache's ownership key with charge counts folded
// (ISS-01M5V7W28574DBWHTR5ATE37Q8, Andrew 2026-10-25: "when i teleport it
// should stay the same and should be able to fully rely on the cache"):
// a teleport turns a games necklace (8) into (7), a new id. Gear counts
// as its name and its version with a bare charge number folded; any
// other version (Charged, Uncharged) and every non-gear id stays itself.
public int chargeFreeFingerprint(Map<Integer, Integer> owned) {
    var keys = new TreeSet<String>();
    for (var e : owned.entrySet()) {
        if (e.getValue() == null || e.getValue() <= 0) continue;
        Gear g = getGear(e.getKey());
        keys.add(g == null ? String.valueOf(e.getKey())
            : g.norm + "|" + (CHARGE.matcher(g.ver).matches() ? "#" : g.ver));
    }
    return keys.hashCode();
}

public Map<Integer, Integer> canonicalizeOwned(Map<Integer, Integer> owned) {
    var result = new HashMap<>(owned);
    for (var entry : owned.entrySet()) {
        Integer base = toBase.get(entry.getKey());
        if (base != null) result.merge(base, entry.getValue(), Integer::sum);
        // The other form of a Swap sceptre (swap_forms.json).
        Integer swap = SWAP.get("" + entry.getKey());
        if (swap != null) result.merge(swap, entry.getValue(), Integer::sum);
    }
    return result;
}

// Community nicknames and activity names -> the monster to show.
// Raids and wave activities map to their final boss - a defensible
// anchor for "what do I wear there". Keys and values are in
// normalizeQuery form.
static final Map<String, String> SEARCH_ALIASES = new HashMap<>();
// Extra search words for one version ("name|version" -> words): the
// Wardens' "p2 phase 2" (ISS-01M5HKWBZNJF0V8ZD58FH9XS5B).
static final Map<String, String> VERSION_TERMS = new HashMap<>();
static final Map<String, Integer> SWAP = new HashMap<>();

static {
    JsonObject aliases = Json.obj("search_aliases.json");
    Json.stringMap(aliases, "aliases", SEARCH_ALIASES);
    Json.stringMap(aliases, "version_terms", VERSION_TERMS);
    Json.intMap(Json.obj("swap_forms.json"), "swap", SWAP);
}

public List<Mob> searchMonsters(String query, int limit) {
    String typed = query == null ? "" : Mob.normalizeQuery(query.trim());
    var result = new ArrayList<Mob>(limit);
    // A nickname's monster first, then what the letters match (field report
    // 2026-11-30: "sara" listed Commander Zilyana alone, Sarachnis was gone).
    for (String text : new String[]{SEARCH_ALIASES.get(typed), typed}) {
    if (text == null || text.isEmpty()) continue;
    var exact = new ArrayList<Mob>();
    var prefix = new ArrayList<Mob>();
    var contains = new ArrayList<Mob>();
    for (Mob monster : monsters) {
        String name = Mob.normalizeQuery(monster.name);
        if (name.equals(text) || String.valueOf(monster.id).equals(text)) {
            exact.add(monster);
        } else if (name.startsWith(text)) {
            prefix.add(monster);
        } else if (monster.searchText().contains(text) || wordsMatch(text, monster)) contains.add(monster);
    }

    // Among same-name versions, surface the fight a player MEANS by the
    // bare name first: post-quest/normal over quest, Awakened, Enraged,
    // Entry/Hard mode or Deep Delve rows (which sort first alphabetically
    // and used to be the silent default for vorkath, the DT2 four, zuk
    // and verzik). Stable sort - corpus order breaks ties, and every
    // version stays reachable further down the hit list.
    // ...and the same rule holds when the query is PARTIAL (field
    // report 2026-08-16: "whisperer" kept returning the Awakened row -
    // "the whisperer" is not an exact match for it, so the version
    // sort never ran on the bucket it landed in).
    for (var bucket : List.of(exact, prefix, contains)) {
        bucket.sort(Comparator.comparingInt(m -> versionTier(m.version)));
        addLimited(result, bucket, limit);
    }
    }
    return result;
}

// Every typed word starts a word of the monster's name, version, id or
// version terms, a trailing "s" forgiven - "tumeken warden" ("tumekens
// warden"), "wardens", "elidinis active", "warden p2" (Andrew 2026-10-22:
// the phase-2 Warden was unsearchable without "toa").
static boolean wordsMatch(String text, Mob monster) {
    String terms = VERSION_TERMS.get(Mob.normalizeQuery(monster.name)
        + "|" + Mob.normalizeQuery(monster.version));
    String[] words = (monster.searchText() + (terms == null ? "" : " " + terms)).split(" +");
    for (String typed : text.split(" +")) {
        if (typed.isEmpty()) continue;
        boolean found = false;
        for (String word : words) {
            if (word.startsWith(typed)
                || typed.length() > 2 && typed.endsWith("s") && word.equals(typed.substring(0, typed.length() - 1))) {
                found = true;
                break;
            }
        }
        if (!found) return false;
    }
    return true;
}

// Lower = a better default for a bare-name search.
static int versionTier(String version) {
    if (version == null || version.isEmpty()) return 1;
    String v = Names.lower(version);
    if (v.contains("post-quest")) return 0;   // the everyday fight
    if (v.contains("normal") || v.contains("serpentine")) return 1;   // normal mode / Zulrah's spawn form
    if (v.contains("awakened") || v.contains("enraged") || v.contains("entry mode")
        || v.contains("deep delve") || v.contains("quest")) {
        return 3;   // scaled/hard variants and quest-only rows: never the default
    }
    // "Hard mode" stays neutral (tier 2): where a true Normal row exists it
    // outranks hard at tier 1 anyway, and ToB's Normal rows stat-collapse
    // INTO the Hard-labeled ones (same defensive block), so for Verzik the
    // hard-labeled row IS the everyday fight's numbers.
    return 2;
}

static <T> void addLimited(List<T> target, List<T> source, int limit) {
    for (T entry : source) {
        if (target.size() >= limit) return;
        if (!target.contains(entry)) target.add(entry);
    }
}

// All ids interchangeable with this one for OWNERSHIP purposes: the
// base plus every variant that canonicalizes to it - so a bank
// highlight for "Abyssal whip" also lights the (or) version, and one
// for a Swap sceptre lights its other form (swap_forms.json).
public Set<Integer> equivalentIds(int itemId) {
    Integer base = toBase.getOrDefault(itemId, itemId);
    var ids = new HashSet<>(List.of(itemId, base, SWAP.getOrDefault("" + base, base)));
    toBase.forEach((variant, b) -> {
        if (ids.contains(b)) ids.add(variant);
    });
    return ids;
}

public Gear getGear(int id) { return gearById.get(id); }


// The corpus items for one equip slot, in getGearItems() order.
public List<Gear> items(Slot slot) { return gearBySlot.get(slot); }


}
