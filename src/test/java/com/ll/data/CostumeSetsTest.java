package com.ll.data;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * "Costume room: full sets only" (field report 2026-11-24, an Ultimate
 * Ironman: "it's finding my partial Blessed D'Hide sets in the POH ... I
 * have yet to complete a set so I can't actually use them"). A UIM cannot
 * take a piece out of the costume room before the entire set it belongs
 * to has been deposited (wiki: Costume room), so a stored piece counts as
 * owned only when every slot of its set is owned somewhere.
 */
class CostumeSetsTest {
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static int id(String name) {
		return id(name, null);
	}

	private static int id(String name, String version) {
		return data.getGearItems().stream()
			.filter(g -> g.name.equalsIgnoreCase(name) && (version == null || version.equalsIgnoreCase(g.version)))
			.findFirst().orElseThrow(() -> new AssertionError("no gear named " + name)).id;
	}

	private static Map<Integer, Integer> one(String... names) {
		Map<Integer, Integer> items = new HashMap<>();
		for (String name : names) items.merge(id(name), 1, Integer::sum);
		return items;
	}

	/** Owned = the stored pieces plus whatever is held elsewhere; returns what still counts. */
	private static Map<Integer, Integer> counted(Map<Integer, Integer> stored, Map<Integer, Integer> elsewhere) {
		Map<Integer, Integer> owned = new HashMap<>(elsewhere);
		stored.forEach((item, n) -> owned.merge(item, n, Integer::sum));
		return CostumeSets.fullSetsOnly(owned, stored, data);
	}

	@Test
	@DisplayName("a stored blessed d'hide body and chaps without the coif and bracers stop counting as owned")
	void partialSetIsHeldBack() {
		Map<Integer, Integer> owned = counted(one("Saradomin d'hide body", "Saradomin chaps"), one("Abyssal whip"));
		assertFalse(owned.containsKey(id("Saradomin d'hide body")));
		assertFalse(owned.containsKey(id("Saradomin chaps")));
		assertEquals(1, owned.get(id("Abyssal whip")), "everything else is untouched");
	}

	@Test
	@DisplayName("all four blessed d'hide pieces in storage count")
	void wholeSetInStorageCounts() {
		Map<Integer, Integer> stored = one("Saradomin coif", "Saradomin d'hide body", "Saradomin chaps", "Saradomin bracers");
		assertEquals(stored, counted(stored, Map.of()));
	}

	@Test
	@DisplayName("a set split between storage and the inventory counts: every piece is owned somewhere")
	void setCompletedByCarriedPiecesCounts() {
		Map<Integer, Integer> owned = counted(one("Saradomin d'hide body", "Saradomin chaps"), one("Saradomin coif", "Saradomin bracers"));
		assertEquals(1, owned.get(id("Saradomin d'hide body")));
		assertEquals(1, owned.get(id("Saradomin chaps")));
	}

	@Test
	@DisplayName("another god's pieces do not complete the set")
	void anotherSetsPiecesDoNotComplete() {
		Map<Integer, Integer> owned = counted(one("Saradomin d'hide body", "Saradomin chaps"), one("Guthix coif", "Guthix bracers"));
		assertFalse(owned.containsKey(id("Saradomin d'hide body")));
		assertEquals(1, owned.get(id("Guthix coif")), "a carried piece always counts");
	}

	@Test
	@DisplayName("blessed d'hide boots and a d'hide shield are stored on their own and always count")
	void singleItemEntriesAlwaysCount() {
		Map<Integer, Integer> stored = one("Saradomin d'hide boots", "Saradomin d'hide shield");
		assertEquals(stored, counted(stored, Map.of()));
	}

	@Test
	@DisplayName("platelegs or plateskirt: either one fills the legs of a gilded set")
	void sameSlotPiecesAreAlternatives() {
		Map<Integer, Integer> skirt = one("Gilded full helm", "Gilded platebody", "Gilded plateskirt", "Gilded kiteshield");
		assertEquals(skirt, counted(skirt, Map.of()));
		Map<Integer, Integer> noLegs = one("Gilded full helm", "Gilded platebody", "Gilded kiteshield");
		assertTrue(counted(noLegs, Map.of()).isEmpty(), "no legs piece at all: the set is not whole");
	}

	@Test
	@DisplayName("a trimmed skill cape counts with its hood and not without it")
	void skillCapeNeedsItsHood() {
		Map<Integer, Integer> cape = new HashMap<>(Map.of(id("Agility cape", "Trimmed"), 1));
		assertTrue(counted(cape, Map.of()).isEmpty());
		assertEquals(1, counted(cape, one("Agility hood")).get(id("Agility cape", "Trimmed")));
	}

	@Test
	@DisplayName("void gloves belong to two sets and count when either one is whole")
	void pieceOfTwoSetsCountsWhenEitherIsWhole() {
		int gloves = id("Void knight gloves", "Normal");
		Map<Integer, Integer> elite = new HashMap<>(Map.of(gloves, 1, id("Elite void top", "Normal"), 1, id("Elite void robe", "Normal"), 1));
		assertEquals(1, counted(elite, Map.of()).get(gloves));
		assertTrue(counted(new HashMap<>(Map.of(gloves, 1)), Map.of()).isEmpty());
	}

	@Test
	@DisplayName("only the stored copy comes off: a second copy carried still counts")
	void carriedCopySurvives() {
		int body = id("Saradomin d'hide body");
		Map<Integer, Integer> owned = counted(one("Saradomin d'hide body"), one("Saradomin d'hide body"));
		assertEquals(1, owned.get(body));
	}

	@Test
	@DisplayName("stored items that are not gear, and an empty costume room, change nothing")
	void nonGearAndEmptyStorageChangeNothing() {
		Map<Integer, Integer> coins = new HashMap<>(Map.of(995, 1000));
		assertEquals(coins, counted(coins, Map.of()));
		Map<Integer, Integer> bank = one("Abyssal whip", "Saradomin d'hide body");
		assertEquals(bank, counted(Map.of(), bank), "a partial set in the bank is not the costume room's business");
	}

	@Test
	@DisplayName("only an Ultimate Ironman has partial sets held back: account type 2, not a normal, iron, hardcore or group account")
	void onlyUltimateIronmenAreBound() {
		// VarbitID.IRONMAN: 0 normal, 1 ironman, 2 ultimate, 3 hardcore, 4 group,
		// 5 hardcore group, 6 unranked group (Andrew 2026-11-27: on by itself
		// for Ultimate Ironmen, no checkbox).
		assertTrue(CostumeSets.binds(2));
		for (int type : new int[] {0, 1, 3, 4, 5, 6}) assertFalse(CostumeSets.binds(type), "account type " + type);
	}

	@Test
	@DisplayName("no set in costume-sets.tsv has a slot the loaded corpus can never fill")
	void noSetIsStuckOnAnUnknownSlot() {
		// The loader drops Leagues rewards and minigame-only gear, so a set made
		// only of those is simply never looked up. A set that MIXES known pieces
		// with a slot of unknown ones could never be whole and would hide the
		// known pieces for good - that is the data error this guards.
		var names = new java.util.HashSet<String>();
		data.getGearItems().forEach(g -> names.add(g.norm));
		assertTrue(CostumeSets.SETS.size() > 300, "the table loaded: " + CostumeSets.SETS.size() + " piece names");
		int live = 0;
		for (var sets : CostumeSets.SETS.values()) {
			for (String[][] set : sets) {
				long fillable = java.util.Arrays.stream(set)
					.filter(slot -> java.util.Arrays.stream(slot).anyMatch(names::contains)).count();
				assertTrue(fillable == 0 || fillable == set.length, java.util.Arrays.deepToString(set));
				if (fillable > 0) live++;
			}
		}
		assertTrue(live > 500, "most sets are made of gear the corpus holds: " + live);
	}
}
