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
 * Field report 2026-11-29 (a tormented demon task): "The Lab is suggesting
 * weapons like the dragonhunter wand to cast the demonbane spells from the
 * arceus spellbook. unfortuntely they don't autocast". The wiki's Autocast
 * page lists ten staves for the Arceuus book: the imbued skull sceptre,
 * both Slayer's staves, Ahrim's staff, the Blue Moon spear, the Staff of
 * the Dead and its toxic twin, the Purging staff, the Master wand and the
 * Kodai wand. Every other staff casts from another book.
 */
class ArceuusAutocastTest {
	private static final String[] CASTERS = {"skull sceptre (i)", "slayer's staff", "slayer's staff (e)", "ahrim's staff",
		"blue moon spear", "staff of the dead", "toxic staff of the dead", "purging staff", "master wand", "kodai wand"};
	private static final String[] OTHERS = {"dragon hunter wand", "staff of light", "staff of balance", "ancient staff",
		"nightmare staff", "harmonised nightmare staff", "smoke battlestaff", "twinflame staff", "skull sceptre"};
	private static Tables data;
	private static Mob demon;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		demon = data.searchMonsters("tormented demon", 1).get(0);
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
		return TestRequests.of(demon, Style.MAGIC, Levels.MAXED, PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			mode, true, false, owned, 1);
	}

	private static boolean casts(String weapon, String spell) {
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		gear.put(Slot.WEAPON, byName(weapon));
		return Optimizer.spellAllowed(req(CandidateMode.ALL_STANDARD, Owned.EMPTY), new Kit(gear), spell(spell));
	}

	@Test
	@DisplayName("the ten staves the wiki lists autocast the demonbane and Grasp spells")
	void theListedStavesCast() {
		for (String weapon : CASTERS) {
			for (String name : new String[] {"Inferior Demonbane", "Superior Demonbane", "Dark Demonbane", "Undead Grasp"}) {
				assertTrue(casts(weapon, name), weapon + " autocasts " + name);
			}
		}
	}

	@Test
	@DisplayName("no other staff autocasts from the Arceuus book: not the dragon hunter wand, the Staff of Light or an ancient staff")
	void noOtherStaffCasts() {
		for (String weapon : OTHERS) {
			for (String name : new String[] {"Inferior Demonbane", "Superior Demonbane", "Dark Demonbane", "Ghostly Grasp",
				"Skeletal Grasp", "Undead Grasp"}) {
				assertFalse(casts(weapon, name), weapon + " must not autocast " + name);
			}
		}
	}

	@Test
	@DisplayName("the other books are untouched: the wand still autocasts Fire Surge, an ancient staff Ice Barrage")
	void otherBooksUntouched() {
		assertTrue(casts("dragon hunter wand", "Fire Surge"));
		assertTrue(casts("ancient staff", "Ice Barrage"));
		assertTrue(casts("staff of light", "Fire Surge"));
		assertFalse(casts("staff of light", "Ice Barrage"));
	}

	private static Result best(String... owns) {
		Map<Integer, Integer> bank = new HashMap<>();
		for (String name : owns) bank.put(byName(name).getId(), 1);
		// Premium runes, so the rune-ownership gate keeps every spell.
		for (int rune : new int[] {565, 560, 566, 21880}) bank.put(rune, 1000);
		List<Result> out = new Optimizer().optimize(data, req(CandidateMode.OWNED_ONLY, new Owned(data.canonicalizeOwned(bank), true)));
		assertFalse(out.isEmpty(), "a magic set for " + String.join(", ", owns));
		return out.get(0);
	}

	@Test
	@DisplayName("a tormented demon with only a dragon hunter wand: the wand casts from a book it can autocast, never a demonbane spell")
	void theWandCastsStandard() {
		Result result = best("dragon hunter wand");
		assertEquals("Dragon hunter wand", result.getKit().weapon().getName());
		assertNotNull(result.getSpellName());
		assertFalse(result.getSpellName().contains("Demonbane"), "the wand was given " + result.getSpellName());
		assertNotEquals("arceuus", spell(result.getSpellName()).getSpellbook());
	}

	@Test
	@DisplayName("with a Slayer's staff beside the wand, a demonbane spell rides the staff that can autocast it")
	void demonbaneRidesALegalStaff() {
		Result staffOnly = best("slayer's staff");
		assertTrue(staffOnly.getSpellName().contains("Demonbane"), "the staff alone casts " + staffOnly.getSpellName());
		Result wandOnly = best("dragon hunter wand");
		Result both = best("dragon hunter wand", "slayer's staff");
		assertEquals(Math.max(staffOnly.getDps(), wandOnly.getDps()), both.getDps(), 1e-9, "the better of the two wins");
		if (both.getSpellName().contains("Demonbane")) assertEquals("Slayer's staff", both.getKit().weapon().getName());
	}
}
