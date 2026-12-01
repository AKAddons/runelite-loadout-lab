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
 * Thammaron's sceptre and the accursed sceptre each have two forms, and a
 * free "Swap" on the item changes one into the other (wiki, read
 * 2026-11-29): the plain form is a powered staff with a built-in spell,
 * the (a) form an ordinary staff that autocasts the standard book
 * (Flames of Zamorak too) and the Ancient Magicks. The Lab had classed
 * both forms as powered staves, so an (a) sceptre never autocast, and it
 * counted the two forms as two separate items.
 */
class SwapSceptreTest {
	private static final int ACCURSED = 27665, ACCURSED_U = 27662, ACCURSED_A = 27679, ACCURSED_AU = 27676;
	private static final int THAMMARON = 22555, THAMMARON_U = 22552, THAMMARON_A = 27788, THAMMARON_AU = 27785;
	private static Tables data;
	private static Mob revenant;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		revenant = data.searchMonsters("revenant demon", 1).get(0);
	}

	private static Spell spell(String name) {
		return data.getSpells().stream().filter(s -> s.getName().equals(name)).findFirst()
			.orElseThrow(() -> new AssertionError("no spell " + name));
	}

	private static Req req(Mob monster, CandidateMode mode, Owned owned) {
		return TestRequests.of(monster, Style.MAGIC, Levels.MAXED, PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			mode, true, false, owned, 1);
	}

	private static Kit wielding(int id) {
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		gear.put(Slot.WEAPON, data.getGear(id));
		return new Kit(gear);
	}

	private static boolean casts(int weapon, String spell) {
		return Optimizer.spellAllowed(req(revenant, CandidateMode.ALL_STANDARD, Owned.EMPTY), wielding(weapon), spell(spell));
	}

	@Test
	@DisplayName("the (a) forms are ordinary staves; the plain forms stay powered staves")
	void onlyThePlainFormIsPowered() {
		for (int id : new int[] {ACCURSED, ACCURSED_U, THAMMARON, THAMMARON_U}) {
			assertTrue(Calc.powered(data.getGear(id)), data.getGear(id).label() + " is a powered staff");
		}
		for (int id : new int[] {ACCURSED_A, ACCURSED_AU, THAMMARON_A, THAMMARON_AU}) {
			assertFalse(Calc.powered(data.getGear(id)), data.getGear(id).label() + " autocasts");
		}
	}

	@Test
	@DisplayName("an (a) sceptre autocasts the standard book, Flames of Zamorak and the Ancient Magicks, never an Arceuus spell")
	void theAutocastFormCasts() {
		for (int id : new int[] {ACCURSED_A, THAMMARON_A}) {
			for (String name : new String[] {"Fire Surge", "Flames of Zamorak", "Ice Barrage", "Blood Barrage", "Smoke Burst"}) {
				assertTrue(casts(id, name), data.getGear(id).getName() + " autocasts " + name);
			}
			assertFalse(casts(id, "Undead Grasp"), data.getGear(id).getName() + " must not autocast Undead Grasp");
		}
		for (int id : new int[] {ACCURSED, THAMMARON}) {
			assertFalse(casts(id, "Ice Barrage"), "the powered form casts only its own spell");
		}
	}

	@Test
	@DisplayName("owning either form is owning both, charged or not, and neither form hides behind the other")
	void eitherFormIsBoth() {
		int[][] families = {{ACCURSED, ACCURSED_U, ACCURSED_A, ACCURSED_AU}, {THAMMARON, THAMMARON_U, THAMMARON_A, THAMMARON_AU}};
		for (int[] family : families) {
			for (int owned : family) {
				Map<Integer, Integer> bank = new HashMap<>();
				bank.put(owned, 1);
				Map<Integer, Integer> counted = data.canonicalizeOwned(bank);
				assertTrue(counted.containsKey(family[0]), data.getGear(owned).label() + " counts as the powered form");
				assertTrue(counted.containsKey(family[2]), data.getGear(owned).label() + " counts as the (a) form");
			}
			assertFalse(data.isVariant(family[0]), "the powered form is still suggested");
			assertFalse(data.isVariant(family[2]), "the (a) form is still suggested");
		}
		Map<Integer, Integer> whip = new HashMap<>();
		whip.put(4151, 1);
		assertEquals(whip, data.canonicalizeOwned(whip), "nothing else gains a second form");
	}

	@Test
	@DisplayName("the wilderness bonus rides the (a) sceptre's spell at revenants")
	void theWildernessBonusRidesTheSpell() {
		Result barrage = new Calc().calculate(req(revenant, CandidateMode.ALL_STANDARD, Owned.EMPTY).withSpell(spell("Ice Barrage")),
			wielding(ACCURSED_A));
		assertNotNull(barrage);
		assertEquals("Ice Barrage", barrage.getSpellName());
		assertTrue(barrage.getCountedBonuses().contains("wilderness weapon: +50% accuracy, +50% damage"),
			"got: " + barrage.getCountedBonuses());
		// Half again on the same cast outside the Wilderness.
		Result outside = new Calc().calculate(req(data.searchMonsters("goblin", 1).get(0), CandidateMode.ALL_STANDARD, Owned.EMPTY)
			.withSpell(spell("Ice Barrage")), wielding(ACCURSED_A));
		assertFalse(outside.getCountedBonuses().contains("wilderness weapon"));
		assertEquals(outside.getMaxHit() * 3 / 2, barrage.getMaxHit());
	}

	@Test
	@DisplayName("the bank highlight for one form lights the other: all four ids are one item to find")
	void theHighlightFindsEitherForm() {
		for (int[] family : new int[][] {{ACCURSED, ACCURSED_U, ACCURSED_A, ACCURSED_AU}, {THAMMARON, THAMMARON_U, THAMMARON_A, THAMMARON_AU}}) {
			for (int suggested : new int[] {family[0], family[2]}) {
				for (int held : family) assertTrue(data.equivalentIds(suggested).contains(held), data.getGear(held).label() + " answers for " + data.getGear(suggested).label());
				assertEquals(4, data.equivalentIds(suggested).size());
			}
		}
		assertTrue(data.equivalentIds(4151).contains(12773), "a whip still finds its volcanic twin");
		assertFalse(data.equivalentIds(4151).contains(ACCURSED));
	}

	private static Result best(int owns) {
		Map<Integer, Integer> bank = new HashMap<>();
		bank.put(owns, 1);
		// Premium runes, so the rune-ownership gate keeps every spell.
		for (int rune : new int[] {565, 560, 566, 21880}) bank.put(rune, 1000);
		List<Result> out = new Optimizer().optimize(data, req(revenant, CandidateMode.OWNED_ONLY, new Owned(data.canonicalizeOwned(bank), true)));
		assertFalse(out.isEmpty(), "a magic set for " + data.getGear(owns).label());
		return out.get(0);
	}

	@Test
	@DisplayName("at revenants the bank's form does not matter: an (a) sceptre and a plain one get the same best magic set")
	void eitherFormGetsTheSameSet() {
		for (int[] pair : new int[][] {{ACCURSED_U, ACCURSED_AU}, {THAMMARON, THAMMARON_A}}) {
			Result plain = best(pair[0]);
			Result autocast = best(pair[1]);
			assertEquals(plain.getKit().weapon().getName(), autocast.getKit().weapon().getName());
			assertEquals(plain.getDps(), autocast.getDps(), 1e-9);
			assertTrue(plain.getDps() > 0);
		}
	}
}
