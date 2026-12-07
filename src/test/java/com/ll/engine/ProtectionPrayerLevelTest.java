package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Defences;
import com.ll.data.Mob;
import com.ll.data.Offence;
import com.ll.data.Slot;
import com.ll.data.Tables;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Damage taken assumes a protection prayer only from the level that
 * unlocks it: Protect from Magic 37, Missiles 40, Melee 43 (Andrew
 * 2026-12-07, after GitHub pull request 21: a low-Prayer account was
 * modelled as protecting, so its card under-read the damage and its
 * ties went to prayer bonus it had no use for).
 */
class ProtectionPrayerLevelTest {
	private static final Kit NAKED = new Kit(new EnumMap<>(Slot.class));
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	/** Graardor-shaped stats on every style, 6 ticks. */
	private static Mob monster(String... styles) {
		return new Mob(1, "Test Boss", "", 600, 255, 4, 250, 80, 0, Defences.ZERO,
			new Offence(280, 350, 350, 80, 120, 43, 100, 40, 0, 0, 6, Arrays.asList(styles)),
			Collections.emptyList(), false, "", 0);
	}

	private static Incoming.Taken at(Mob mob, int prayer) {
		return Incoming.calculate(mob, NAKED, 99, 99, 0, prayer);
	}

	@Test
	@DisplayName("each protection prayer blocks from its own level: Magic at 37, Missiles at 40, Melee at 43")
	void eachPrayerHasItsLevel() {
		Object[][] rows = {{"Magic", "Protect from Magic", 37}, {"Ranged", "Protect from Missiles", 40},
			{"Crush", "Protect from Melee", 43}};
		for (Object[] row : rows) {
			Mob mob = monster((String) row[0]);
			int level = (Integer) row[2];
			Incoming.Taken below = at(mob, level - 1);
			assertNull(below.protectPrayer, row[1] + " at " + (level - 1));
			assertTrue(below.tot > 0, "the " + row[0] + " attack lands");
			assertEquals(below.unprayed, below.tot, 1e-12, "nothing is prayed away");
			assertEquals(row[1], below.low, "the card can say which prayer is out of reach");
			Incoming.Taken reach = at(mob, level);
			assertEquals(row[1], reach.protectPrayer);
			assertEquals(0, reach.tot, 1e-12);
			assertNull(reach.low);
		}
	}

	@Test
	@DisplayName("a monster that swings and casts is answered with the prayer in reach: Protect from Magic at 40, nothing at 36")
	void picksAmongThePrayersInReach() {
		Mob mob = monster("Crush", "Magic");
		Incoming.Taken full = at(mob, 99);
		Incoming.Taken part = at(mob, 40);
		Incoming.Taken none = at(mob, 36);
		assertEquals("Protect from Magic", part.protectPrayer);
		assertNull(part.low, "a prayer is up, so nothing to explain");
		assertNull(none.protectPrayer);
		assertEquals(none.unprayed, none.tot, 1e-12);
		assertTrue(full.tot <= part.tot && part.tot < none.tot, full.tot + " <= " + part.tot + " < " + none.tot);
	}

	@Test
	@DisplayName("the 99 Prayer answer is the one the five-argument call has always given")
	void maxedIsUnchanged() {
		Mob mob = monster("Crush", "Magic");
		Incoming.Taken old = Incoming.calculate(mob, NAKED, 99, 99, 0);
		assertEquals(old.tot, at(mob, 99).tot, 1e-12);
		assertEquals(old.protectPrayer, at(mob, 99).protectPrayer);
	}

	@Test
	@DisplayName("the Whisperer's volleys land in full on an account that cannot pray against them")
	void onCuePrayersNeedTheLevelToo() {
		Mob whisperer = data.searchMonsters("the whisperer", 1).get(0);
		Incoming.Taken high = at(whisperer, 99);
		Incoming.Taken low = at(whisperer, 1);
		assertTrue(low.tot > high.tot, low.tot + " > " + high.tot);
		assertEquals(low.unprayed, low.tot, 1e-9);
		assertNull(low.protectPrayer);
		assertTrue(high.threats.stream().anyMatch(t -> t.style.contains("prayed on cue")));
		assertTrue(low.threats.stream().noneMatch(t -> t.style.contains("prayed on cue")));
	}

	@Test
	@DisplayName("Vorkath's dragonfire is not cut by Protect from Magic below 37 Prayer")
	void dragonfireNeedsTheLevelToo() {
		Mob vorkath = data.searchMonsters("vorkath", 1).get(0);
		Incoming.Taken low = at(vorkath, 36);
		assertTrue(low.tot > at(vorkath, 99).tot);
		assertEquals(low.unprayed, low.tot, 1e-9);
	}

	@Test
	@DisplayName("the search scores a set with the same low-Prayer number the card shows")
	void theBeamMatchesTheCard() {
		Mob mob = monster("Crush", "Magic");
		Req request = TestRequests.of(mob, Style.MELEE, new Levels(99, 99, 99, 99, 99, 40, 99), PrayerBonuses.NONE,
			null, 0, CandidateMode.ALL_STANDARD, true, false, Owned.EMPTY, 1);
		assertEquals(at(mob, 40).tot, Incoming.Prepared.of(request).tot(NAKED), 1e-12);
	}
}
