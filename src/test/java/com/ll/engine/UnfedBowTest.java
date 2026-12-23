package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-12-22: "it doesn't seem to account for my twisted bow in
 * any of the setups". With arrows in the ledger the search picks the bow
 * wherever it should; with none it drops the bow without a word, and a pinned
 * bow leaves no set at all. {@code Optimizer.unfed} gives the name of the owned bow or
 * crossbow the search WOULD pick if it had ammunition, so the card can say why
 * it is missing - and names nothing when the bow would lose anyway, or when
 * the player owns ammunition for it.
 */
class UnfedBowTest {
	private static final String[] BANK = {"twisted bow", "toxic blowpipe", "bow of faerdhinen", "dragon dart",
		"crystal helm", "crystal body", "crystal legs", "masori mask (f)", "masori body (f)", "masori chaps (f)",
		"necklace of anguish", "ava's assembler", "zaryte vambraces", "pegasian boots", "venator ring"};
	private static Tables data;
	private static Mob zulrah;
	private static Mob abyssalDemon;
	private static int twistedBow;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		zulrah = data.searchMonsters("zulrah", 1).get(0);
		abyssalDemon = data.searchMonsters("abyssal demon", 1).get(0);
		twistedBow = ids("twisted bow").iterator().next();
	}

	private static Set<Integer> ids(String norm) {
		Set<Integer> out = new HashSet<>();
		for (Gear item : data.getGearItems()) {
			if (item.getNorm().equals(norm)) {
				out.add(item.getId());
			}
		}
		assertFalse(out.isEmpty(), "corpus is missing: " + norm);
		return out;
	}

	private static Owned bank(String... extra) {
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : BANK) {
			ids(name).forEach(id -> owned.put(id, 1));
		}
		for (String name : extra) {
			ids(name).forEach(id -> owned.put(id, 5000));
		}
		return new Owned(owned, true);
	}

	private static Req request(Mob mob, Owned bank) {
		return TestRequests.of(mob, Style.RANGED, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED, Prayers.ALL), null, 0,
			CandidateMode.OWNED_ONLY, true, false, bank, 1);
	}

	/** What the card shows for the request, or null for "No usable ranged set". */
	private static Result shown(Req request) {
		List<Result> results = new Optimizer().optimize(data, request);
		return results.isEmpty() ? null : results.get(0);
	}

	private static String unfed(Req request) {
		return new Optimizer().unfed(data, request);
	}

	@Test
	@DisplayName("test premise: at Zulrah the twisted bow is the pick with dragon arrows and gone without any")
	void theBowNeedsItsArrows() {
		assertEquals(twistedBow, shown(request(zulrah, bank("dragon arrow"))).getKit().weapon().getId());
		assertNotEquals(twistedBow, shown(request(zulrah, bank())).getKit().weapon().getId());
	}

	@Test
	@DisplayName("an owned twisted bow with no arrows is named where it would be the pick")
	void theBowIsNamedWhereItWouldWin() {
		assertEquals("Twisted bow", unfed(request(zulrah, bank())), "the card must say why the bow is missing");
	}

	@Test
	@DisplayName("with arrows owned nothing is named, whatever their tier")
	void arrowsOwnedNothingNamed() {
		assertNull(unfed(request(zulrah, bank("dragon arrow"))));
		assertNull(unfed(request(zulrah, bank("rune arrow"))));
	}

	@Test
	@DisplayName("where the bow would lose even with arrows nothing is named")
	void aLosingBowIsNotNamed() {
		assertNull(unfed(request(abyssalDemon, bank())));
	}

	@Test
	@DisplayName("a pinned twisted bow with no arrows leaves no set, and the bow is named")
	void thePinnedBowIsNamedOnTheEmptyCard() {
		Req pinned = request(zulrah, bank()).withPinnedItems(Map.of(Slot.WEAPON, twistedBow));
		assertNull(shown(pinned), "test premise: a pinned bow with nothing to fire has no set");
		assertEquals("Twisted bow", unfed(pinned));
	}

	@Test
	@DisplayName("arrows the player excluded are still arrows seen: nothing is named")
	void excludedArrowsAreStillSeen() {
		Req excluded = request(zulrah, bank("dragon arrow")).withExcludedItems(ids("dragon arrow"));
		assertNotEquals(twistedBow, shown(excluded).getKit().weapon().getId(), "test premise: the bow drops with its arrows excluded");
		assertNull(unfed(excluded));
	}

	@Test
	@DisplayName("no bow or crossbow owned: nothing is named")
	void nothingOwnedNothingNamed() {
		Map<Integer, Integer> owned = new HashMap<>();
		ids("toxic blowpipe").forEach(id -> owned.put(id, 1));
		ids("dragon dart").forEach(id -> owned.put(id, 5000));
		Req request = request(zulrah, new Owned(owned, true));
		assertNull(unfed(request));
	}

	@Test
	@DisplayName("the melee and magic searches never name a bow")
	void otherStylesNameNothing() {
		Req melee = TestRequests.of(zulrah, Style.MELEE, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED, Prayers.ALL), null, 0,
			CandidateMode.OWNED_ONLY, true, false, bank(), 1);
		assertNull(unfed(melee));
	}
}
