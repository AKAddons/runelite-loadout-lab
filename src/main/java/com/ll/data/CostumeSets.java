package com.ll.data;

import java.util.*;

// POH costume room sets, held to whole sets for an Ultimate Ironman (field report
// 2026-11-24, an Ultimate Ironman: "it's finding my partial Blessed D'Hide
// sets in the POH ... I have yet to complete a set so I can't actually use
// them"). A UIM cannot take a piece out before the entire set it belongs
// to has been deposited (wiki: Costume room).
// <p>costume-sets.tsv (scripts/gen_costume_sets.py; regenerate there,
// never edit the TSV) names each set's pieces one column per equip slot,
// the pieces sharing a slot |-joined: platelegs or plateskirt, a trimmed
// or untrimmed cape - any one fills the slot. Entries of a single slot
// (the blessed d'hide boots, a void helm) are not in the table: always
// whole.
public class CostumeSets {
// Piece name (Gear.norm) -> the sets it belongs to, each set an array of
// slots, each slot its alternatives.
static final Map<String, List<String[][]>> SETS = new HashMap<>();

static {
    for (String row : Json.tsv("costume-sets.tsv").values()) {
        String[][] set = Arrays.stream(row.split("\t")).map(slot -> slot.split("\\|")).toArray(String[][]::new);
        for (String[] slot : set) for (String piece : slot) SETS.computeIfAbsent(piece, k -> new ArrayList<>()).add(set);
    }
}

// VarbitID.IRONMAN's value for an Ultimate Ironman, the only account the
// rule binds: everyone else stores and takes pieces freely.
public static boolean binds(int accountType) { return accountType == 2; }

// owned, less each stored piece whose set is not whole. A set is whole
// when every slot of it is owned SOMEWHERE - storage, bank or carried: a
// set split between the costume room and the inventory is one deposit
// from usable, and one that was whole and had a piece taken out still
// is. Only the stored quantity comes off, so a second copy held
// elsewhere keeps counting. Mutates and returns owned.
public static Map<Integer, Integer> fullSetsOnly(Map<Integer, Integer> owned, Map<Integer, Integer> stored, Tables data) {
    Set<String> have = null;
    for (var held : stored.entrySet()) {
        var sets = SETS.get(name(data, held.getKey()));
        if (sets == null) continue;
        if (have == null) {
            have = new HashSet<>();
            for (var e : owned.entrySet()) if (e.getValue() > 0) have.add(name(data, e.getKey()));
        }
        var names = have;
        if (sets.stream().noneMatch(set -> Arrays.stream(set).allMatch(slot -> Arrays.stream(slot).anyMatch(names::contains)))) {
            owned.computeIfPresent(held.getKey(), (id, n) -> n > held.getValue() ? n - held.getValue() : null);
        }
    }
    return owned;
}

// The gear name of an item or of the base its variant stands for; null
// when it is not gear.
static String name(Tables data, int id) {
    Gear gear = data.getGear(data.toBase.getOrDefault(id, id));
    if (gear == null) gear = data.getGear(id);
    return gear == null ? null : gear.norm;
}
}
