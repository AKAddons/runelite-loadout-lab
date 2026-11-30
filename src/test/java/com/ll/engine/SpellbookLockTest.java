package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Tables;
import com.ll.data.Mob;
import java.util.List;
import org.junit.Assert;
import org.junit.Test;

public class SpellbookLockTest {
	private static Tables data;

	private static Tables data() {
		if (data == null) {
			data = new DataService().load();
		}
		return data;
	}

	@Test
	public void lockRestrictsAutoSpellToTheChosenBook() {
		Mob td = data().searchMonsters("tormented demon", 1).get(0);
		Req base = new Req(
			td, Style.MAGIC, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			CandidateMode.ALL_STANDARD, true, false,
			Owned.EMPTY, Profile.MAXED, 1);

		// Unlocked vs demons: arceuus demonbane or a powered staff wins.
		Result any = new Optimizer().optimize(data(), base).get(0);
		Assert.assertTrue(any.getSpellName() == null
			|| any.getSpellName().contains("Demonbane"));

		// Locked to standard: no arceuus spell may appear.
		Result standard = new Optimizer().optimize(data(),
			base.withSpellbookLock("standard")).get(0);
		if (standard.getSpellName() != null) {
			Assert.assertEquals("standard", bookOf(standard.getSpellName()));
		}

		// Locked to ancient: the pick is an ancient spell or a powered staff.
		Result ancient = new Optimizer().optimize(data(),
			base.withSpellbookLock("ancient")).get(0);
		if (ancient.getSpellName() != null) {
			Assert.assertEquals("ancient", bookOf(ancient.getSpellName()));
		}
	}

	@Test
	public void anAncientLockGivesARealBarrageOrNoResult() {
		Mob graardor = data().searchMonsters("general graardor", 1).get(0);
		java.util.Map<Integer, Integer> owned = new java.util.HashMap<>();
		// The Purging staff cannot autocast Ancients (wiki, 2026-11-29; the
		// July fix said it could), the Kodai wand can.
		data().getGearItems().stream().filter(g -> g.getName().equalsIgnoreCase("Purging staff") || g.getName().equalsIgnoreCase("Kodai wand"))
			.forEach(g -> owned.put(g.getId(), 1));
		// Premium runes: the rune-ownership gate (0.4.1) would otherwise
		// drop the blood/death spells and shift the arithmetic this test
		// pins - rune poverty has its own net (SpellRuneWiringTest).
		owned.put(565, 1000);   // blood
		owned.put(560, 1000);   // death
		owned.put(566, 1000);   // soul
		owned.put(21880, 1000); // wrath
		Req ancientLock = new Req(
			graardor, Style.MAGIC, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			CandidateMode.OWNED_ONLY, true, false,
			new Owned(owned, true), Profile.MAXED, 1)
			.withSpellbookLock("ancient");
		List<Result> results = new Optimizer().optimize(data(), ancientLock);
		// A real barrage result off the wand, never a spell-less max-0
		// garbage row on the Purging staff (the field 0.04-dps report).
		Assert.assertFalse(results.isEmpty());
		for (Result result : results) {
			Assert.assertNotNull(result.getSpellName());
			Assert.assertTrue(result.getMaxHit() > 0);
			Assert.assertNotEquals("Purging staff", result.getKit().weapon().getName());
		}
	}

	private static String bookOf(String spellName) {
		return data().getSpells().stream()
			.filter(s -> s.getName().equals(spellName))
			.findFirst().orElseThrow(AssertionError::new).getSpellbook();
	}

	@Test
	public void eyeOfAyakEvaluatesAsAPoweredStaffInTheOptimizer() {
		// The optimizer once had its own powered-staff list missing the
		// eye of ayak, sending it down the autocast path. A powered staff
		// result carries no spell name.
		com.ll.data.Tables data = new com.ll.data.DataService().load();
		com.ll.data.Mob zulrah = data.searchMonsters("zulrah", 1).get(0);
		java.util.Map<Integer, Integer> owned = java.util.Map.of(31113, 1); // eye of ayak (charged)
		Req req = TestRequests.of(zulrah, Style.MAGIC,
			Levels.MAXED, PrayerBonuses.bestAvailable(Levels.MAXED, Prayers.ALL),
			null, 0, CandidateMode.OWNED_ONLY, true, false,
			new com.ll.engine.Owned(data.canonicalizeOwned(owned), true), 1);
		java.util.List<Result> out = new Optimizer().optimize(data, req);
		org.junit.Assert.assertFalse(out.isEmpty());
		org.junit.Assert.assertEquals("Eye of Ayak", out.get(0).getKit().weapon().getName());
		org.junit.Assert.assertNull("powered staff results carry no spell name",
			out.get(0).getSpellName());
		org.junit.Assert.assertTrue(out.get(0).getDps() > 0);
	}
}
