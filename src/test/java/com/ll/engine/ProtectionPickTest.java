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
 * Andrew 2026-12-09, in the client: "i can set my offensive prayer to none
 * but i can't set my defensive prayer to none". The pick sits on the card's
 * damage-taken line; here, what it does to the number: no protection prayer
 * is run at all, camped or on cue, whatever the Prayer level.
 */
class ProtectionPickTest {
	private static final Kit NAKED = new Kit(new EnumMap<>(Slot.class));
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Mob monster(String... styles) {
		return new Mob(1, "Test Boss", "", 600, 255, 4, 250, 80, 0, Defences.ZERO,
			new Offence(280, 350, 350, 80, 120, 43, 100, 40, 0, 0, 6, Arrays.asList(styles)),
			Collections.emptyList(), false, "", 0);
	}

	/** A Prayer level below zero is the None pick. */
	private static Incoming.Taken picked(Mob mob) {
		return Incoming.calculate(mob, NAKED, 99, 99, 0, -1);
	}

	@Test
	@DisplayName("a None pick prays nothing away at 99 Prayer, and the card can name the prayer that is off")
	void nothingIsPrayedAway() {
		Mob mob = monster("Crush");
		Incoming.Taken auto = Incoming.calculate(mob, NAKED, 99, 99, 0, 99);
		Incoming.Taken none = picked(mob);
		assertEquals("Protect from Melee", auto.protectPrayer);
		assertFalse(auto.off);
		assertNull(none.protectPrayer);
		assertTrue(none.off, "the card says it is a pick, not a level");
		assertEquals("Protect from Melee", none.low, "the prayer that would have helped");
		assertTrue(none.tot > auto.tot, auto.tot + " -> " + none.tot);
		assertEquals(none.unprayed, none.tot, 1e-12);
		assertEquals(auto.unprayed, none.tot, 1e-12, "the unprayed number the tooltip already showed");
	}

	@Test
	@DisplayName("a None pick drops the prayers prayed on cue too: the Whisperer's volleys land in full")
	void onCuePrayersAreOffToo() {
		Mob whisperer = data.searchMonsters("the whisperer", 1).get(0);
		Incoming.Taken auto = Incoming.calculate(whisperer, NAKED, 99, 99, 0, 99);
		Incoming.Taken none = picked(whisperer);
		assertTrue(none.tot > auto.tot, auto.tot + " -> " + none.tot);
		assertEquals(none.unprayed, none.tot, 1e-9);
		assertTrue(none.threats.stream().noneMatch(t -> t.style.contains("prayed on cue")));
	}

	@Test
	@DisplayName("a None pick leaves Vorkath's dragonfire uncut by Protect from Magic")
	void dragonfireIsUncut() {
		Mob vorkath = data.searchMonsters("vorkath", 1).get(0);
		Incoming.Taken none = picked(vorkath);
		assertTrue(none.tot > Incoming.calculate(vorkath, NAKED, 99, 99, 0, 99).tot);
		assertEquals(none.unprayed, none.tot, 1e-9);
	}

	@Test
	@DisplayName("the search scores a set with the unprotected number, and prayer bonus stops breaking its ties")
	void theBeamFollowsThePick() {
		Mob mob = monster("Crush", "Magic");
		Req auto = TestRequests.of(mob, Style.MELEE, Levels.MAXED, PrayerBonuses.NONE,
			null, 0, CandidateMode.ALL_STANDARD, true, false, Owned.EMPTY, 1);
		Req none = auto.withNoProtect(true);
		assertEquals(picked(mob).tot, Incoming.Prepared.of(none).tot(NAKED), 1e-12);
		assertTrue(Incoming.Prepared.of(none).tot(NAKED) > Incoming.Prepared.of(auto).tot(NAKED));
		assertTrue(auto.praying(), "a protection prayer drains");
		assertFalse(none.praying(), "no prayer at all: prayer bonus is worth nothing");
	}
}
