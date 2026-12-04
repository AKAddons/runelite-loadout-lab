package com.ll.collection;

import java.util.Map;

// Dizana's quiver as a ledger source (field report 2026-12-03: bolts
// moved into the quiver left the ledger, and the Ascension crossbows,
// which fire nothing else, fell off the ranged set). The quiver is not
// an item container: one varp holds the ammunition's item id, another
// its count.
public class QuiverScan {

// The quiver's one stack; nothing when it is empty.
public static Map<Integer, Integer> items(int itemId, int amount) {
    return itemId > 0 && amount > 0 ? Map.of(itemId, amount) : Map.of();
}
}
