package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Spell;
import com.ll.data.SpellRunes;
import com.ll.data.Tables;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-12-16: a player with blood runes banked was always told
 * to autocast a Wave spell, and excluding the blood rune changed nothing -
 * exclusions reached the gear pools only. An excluded rune now takes every
 * spell that needs it out of the automatic pick.
 */
class ExcludedRuneSpellTest {
	private static final int FIRE = 554;
	private static final int DEATH = 560;
	private static final int BLOOD = 565;

	private static Tables data;
	private static Mob zulrah;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		zulrah = data.searchMonsters("zulrah", 1).get(0);
	}

	/** Blood and death runes banked, no wrath: Waves top the owned pool. */
	private static Owned runes() {
		Map<Integer, Integer> owned = new HashMap<>();
		owned.put(BLOOD, 1000);
		owned.put(DEATH, 1000);
		return new Owned(owned, true);
	}

	private static Req request(CandidateMode mode, Set<Integer> excluded) {
		return new Req(
			zulrah, Style.MAGIC, Levels.MAXED,
			PrayerBonuses.NONE, null, 0,
			mode, true, false,
			runes(), Profile.MAXED, 1)
			.withExcludedItems(excluded);
	}

	private static boolean holds(List<Spell> pool, String word) {
		for (Spell spell : pool) {
			if (spell.getName().endsWith(" " + word)) {
				return true;
			}
		}
		return false;
	}

	@Test
	@DisplayName("test premise: with blood runes banked the pool holds Wave spells")
	void wavesAreInThePoolByDefault() {
		assertTrue(holds(Optimizer.spellsFor(data, request(CandidateMode.OWNED_ONLY, Set.of())), "Wave"));
	}

	@Test
	@DisplayName("an excluded blood rune takes the Wave spells out and leaves the Blasts in")
	void excludedBloodRuneDropsWaves() {
		List<Spell> pool = Optimizer.spellsFor(data, request(CandidateMode.OWNED_ONLY, Set.of(BLOOD)));
		for (Spell spell : pool) {
			assertTrue(SpellRunes.runesAllowed(spell.getName(), Set.of(BLOOD)),
				spell.getName() + " needs the excluded blood rune");
		}
		assertFalse(holds(pool, "Wave"), "no Wave spell may survive");
		assertTrue(holds(pool, "Blast"), "the death-rune tier is the next one down");
	}

	@Test
	@DisplayName("the exclusion holds with an upgrade budget too")
	void excludedRuneHoldsInBudgetMode() {
		List<Spell> pool = Optimizer.spellsFor(data, request(CandidateMode.OWNED_OR_BUDGET, Set.of(BLOOD)));
		assertFalse(holds(pool, "Wave"), "a budget must not buy back an excluded rune");
		assertFalse(holds(pool, "Barrage"), "barrages cost blood runes as well");
	}

	@Test
	@DisplayName("the whole search follows: a banked staff autocasts a Blast once the blood rune is excluded")
	void theSearchPicksASpellWithoutTheExcludedRune() {
		Map<Integer, Integer> bank = new HashMap<>();
		bank.put(BLOOD, 1000);
		bank.put(DEATH, 1000);
		for (Gear item : data.getGearItems()) {
			if (item.getNorm().equals("mystic fire staff")) {
				bank.put(item.id, 1);
			}
		}
		assertEquals(3, bank.size(), "test premise: the corpus holds the staff");
		Req request = new Req(
			zulrah, Style.MAGIC, Levels.MAXED,
			PrayerBonuses.NONE, null, 0,
			CandidateMode.OWNED_ONLY, true, false,
			new Owned(bank, true), Profile.MAXED, 1);
		List<Result> before = new Optimizer().optimize(data, request);
		assertTrue(before.get(0).getSpellName().endsWith(" Wave"),
			"test premise: the Wave is the pick, got " + before.get(0).getSpellName());
		List<Result> after = new Optimizer().optimize(data, request.withExcludedItems(Set.of(BLOOD)));
		assertFalse(after.isEmpty());
		assertTrue(after.get(0).getSpellName().endsWith(" Blast"),
			"the next tier down is the pick, got " + after.get(0).getSpellName());
	}

	@Test
	@DisplayName("an excluded elemental rune drops nothing: a staff or tome can pay for it")
	void excludedElementalRuneIsLeftAlone() {
		List<Spell> all = Optimizer.spellsFor(data, request(CandidateMode.OWNED_ONLY, Set.of()));
		List<Spell> noFire = Optimizer.spellsFor(data, request(CandidateMode.OWNED_ONLY, Set.of(FIRE)));
		assertEquals(all, noFire);
	}

	@Test
	@DisplayName("a spell the rune table does not know is never ruled out")
	void unknownSpellsPass() {
		assertTrue(SpellRunes.runesAllowed("No Such Spell", Set.of(BLOOD)));
		assertTrue(SpellRunes.runesAllowed(null, Set.of(BLOOD)));
		assertTrue(SpellRunes.runesAllowed("Fire Wave", Set.of()));
		assertFalse(SpellRunes.runesAllowed("Fire Wave", Set.of(BLOOD)));
	}
}
