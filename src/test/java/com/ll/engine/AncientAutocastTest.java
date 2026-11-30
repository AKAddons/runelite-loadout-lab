package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Spell;
import com.ll.data.Tables;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The wiki's Autocast page (read 2026-11-29) lists the staves that
 * autocast the Ancient Magicks: the ancient staff, the ancient sceptre and
 * its four variants, Thammaron's sceptre (a), the accursed sceptre (a),
 * Ahrim's staff, the Blue Moon spear, the Master wand, the dragon hunter
 * wand, the Kodai wand, and the plain, eldritch and volatile Nightmare
 * staves. The Purging staff is not among them (its own page: Ancient
 * Magicks, No), though the Lab had let it since July. The two (a) sceptres
 * are left out here: the Lab still treats them as powered staves.
 */
class AncientAutocastTest {
	private static final String[] CASTERS = {"ancient staff", "ancient sceptre", "blood ancient sceptre", "ice ancient sceptre",
		"shadow ancient sceptre", "smoke ancient sceptre", "ahrim's staff", "blue moon spear", "master wand",
		"dragon hunter wand", "kodai wand", "nightmare staff", "eldritch nightmare staff", "volatile nightmare staff"};
	private static final String[] OTHERS = {"purging staff", "harmonised nightmare staff", "staff of the dead",
		"toxic staff of the dead", "staff of light", "slayer's staff", "smoke battlestaff", "skull sceptre (i)"};
	private static final String[] SPELLS = {"Ice Barrage", "Blood Barrage", "Shadow Blitz", "Smoke Burst", "Ice Rush"};
	private static Tables data;
	private static Mob graardor;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		graardor = data.searchMonsters("general graardor", 1).get(0);
	}

	private static Gear byName(String norm) {
		for (Gear g : data.getGearItems()) {
			if (g.getNorm().equals(norm) && g.isStandardGear()) return g;
		}
		throw new AssertionError("corpus is missing: " + norm);
	}

	private static Spell spell(String name) {
		return data.getSpells().stream().filter(s -> s.getName().equals(name)).findFirst()
			.orElseThrow(() -> new AssertionError("no spell " + name));
	}

	private static Req req(CandidateMode mode, Owned owned) {
		return TestRequests.of(graardor, Style.MAGIC, Levels.MAXED, PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			mode, true, false, owned, 1);
	}

	private static boolean casts(String weapon, String spell) {
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		gear.put(Slot.WEAPON, byName(weapon));
		return Optimizer.spellAllowed(req(CandidateMode.ALL_STANDARD, Owned.EMPTY), new Kit(gear), spell(spell));
	}

	@Test
	@DisplayName("the staves the wiki lists autocast the Ancient Magicks: Ahrim's staff and the dragon hunter wand too")
	void theListedStavesCast() {
		for (String weapon : CASTERS) {
			for (String name : SPELLS) assertTrue(casts(weapon, name), weapon + " autocasts " + name);
		}
	}

	@Test
	@DisplayName("no other staff autocasts the Ancient Magicks: not the Purging staff, the harmonised staff or a Staff of the Dead")
	void noOtherStaffCasts() {
		for (String weapon : OTHERS) {
			for (String name : SPELLS) assertFalse(casts(weapon, name), weapon + " must not autocast " + name);
		}
	}

	@Test
	@DisplayName("the Purging staff keeps its own two books: Fire Surge and Dark Demonbane at a demon")
	void thePurgingStaffKeepsItsBooks() {
		assertTrue(casts("purging staff", "Fire Surge"));
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		gear.put(Slot.WEAPON, byName("purging staff"));
		Req demon = TestRequests.of(data.searchMonsters("tormented demon", 1).get(0), Style.MAGIC, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED), null, 0, CandidateMode.ALL_STANDARD, true, false, Owned.EMPTY, 1);
		assertTrue(Optimizer.spellAllowed(demon, new Kit(gear), spell("Dark Demonbane")));
	}

	private static List<Result> locked(String... owns) {
		Map<Integer, Integer> bank = new HashMap<>();
		for (String name : owns) bank.put(byName(name).getId(), 1);
		// Premium runes, so the rune-ownership gate keeps every spell.
		for (int rune : new int[] {565, 560, 566, 21880}) bank.put(rune, 1000);
		return new Optimizer().optimize(data,
			req(CandidateMode.OWNED_ONLY, new Owned(data.canonicalizeOwned(bank), true)).withSpellbookLock("ancient"));
	}

	@Test
	@DisplayName("locked to Ancients with only a Purging staff: no magic set, never a row that casts nothing")
	void thePurgingStaffAloneHasNoAncientSet() {
		assertTrue(locked("purging staff").isEmpty(), "the Purging staff cannot autocast an Ancient spell");
	}

	@Test
	@DisplayName("locked to Ancients with a dragon hunter wand beside the Purging staff: the wand casts the Ancient spell")
	void theWandCastsAncients() {
		List<Result> out = locked("purging staff", "dragon hunter wand");
		assertFalse(out.isEmpty(), "the wand autocasts Ancients");
		Result best = out.get(0);
		assertEquals("Dragon hunter wand", best.getKit().weapon().getName());
		assertEquals("ancient", spell(best.getSpellName()).getSpellbook());
		assertTrue(best.getMaxHit() > 0);
	}
}
