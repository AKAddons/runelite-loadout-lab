package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-12-18 (Calvar'ion, Risk 300k, Task off): "the correct
 * answer here would include Salve (e)". Since July a risk-capped search had
 * refused any set that left a rebuild item (the salve line, imbued rings and
 * masks) to be lost on death, whatever the cap - so no cap, however high,
 * ever wore the salve. Andrew 2026-12-21: let the cap decide. The rebuild
 * errand is priced into the risk (salve (e): 100k) and the cap is the dial;
 * a player who never wants to risk an item flags it "Only bring if protected
 * on death".
 */
class RebuildItemsUnderCapTest {
	private static Tables data;
	private static Mob calvarion;
	private static Owned bank;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		calvarion = data.searchMonsters("calvar'ion", 1).get(0);
		assertTrue(calvarion.is("undead"), "test premise: Calvar'ion is undead");
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : new String[]{"slayer helmet (i)", "helm of neitiznot", "salve amulet (e)",
			"amulet of torture", "amulet of glory", "zombie axe", "dragon defender", "fighter torso",
			"obsidian platelegs", "barrows gloves", "dragon boots", "berserker ring (i)", "fire cape",
			"proselyte hauberk", "proselyte cuisse", "climbing boots", "combat bracelet"}) {
			owned.put(byName(name).id, 1);
		}
		bank = new Owned(owned, true);
	}

	private static Gear byName(String norm) {
		for (Gear item : data.getGearItems()) {
			if (item.getNorm().equals(norm)) {
				return item;
			}
		}
		throw new AssertionError("corpus is missing: " + norm);
	}

	private static Req request(boolean onTask) {
		return TestRequests.of(calvarion, Style.MELEE, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED, Prayers.ALL), null, 0,
			CandidateMode.OWNED_ONLY, true, onTask, bank, 1);
	}

	private static Result best(Req request) {
		Optimizer optimizer = new Optimizer();
		List<Result> results = optimizer.optimize(data, request);
		assertFalse(results.isEmpty(), "the search found no set");
		return optimizer.fillDpsNeutralSlots(data, request, results.get(0));
	}

	private static String neck(Result result) {
		Gear neck = result.getKit().get(Slot.NECK);
		return neck == null ? "" : neck.getNorm();
	}

	@Test
	@DisplayName("at a 300k cap the Salve amulet (e) is worn: its 100k errand fits, and the whole risk stays under the cap")
	void theCapLetsTheSalveIn() {
		Result result = best(request(false).withMaxTr(3).withRiskBudgetGp(300_000));
		assertEquals("salve amulet (e)", neck(result));
		PvpRisk.Assessment risk = PvpRisk.assess(result.getKit(), null, 3);
		assertTrue(risk.riskGp <= 300_000, "risks " + risk.riskGp);
		assertTrue(risk.riskGp >= 100_000, "the errand is in the risk: " + risk.riskGp);
		assertTrue(result.getCountedBonuses().toString().contains("salve amulet (e)"), "and its bonus is counted");
	}

	@Test
	@DisplayName("at a 50k cap it is left out: the errand alone is over the cap")
	void aLowCapStillLeavesItOut() {
		Result result = best(request(false).withMaxTr(3).withRiskBudgetGp(50_000));
		assertNotEquals("salve amulet (e)", neck(result));
		assertTrue(PvpRisk.assess(result.getKit(), null, 3).riskGp <= 50_000);
	}

	@Test
	@DisplayName("flagged Only bring if protected, it is left out at any cap")
	void theProtectOnlyFlagStillKeepsItHome() {
		Result result = best(request(false).withMaxTr(3).withRiskBudgetGp(5_000_000)
			.withProtectOnlyItems(Set.of(byName("salve amulet (e)").id)));
		assertNotEquals("salve amulet (e)", neck(result));
	}

	@Test
	@DisplayName("no cap: the salve is the answer on and off task")
	void uncappedWearsTheSalve() {
		assertEquals("salve amulet (e)", neck(best(request(false))));
		assertEquals("salve amulet (e)", neck(best(request(true))));
	}

	@Test
	@DisplayName("Task off: a worn slayer helmet (i) adds no bonus (the report's guessed cause)")
	void offTaskCountsNoSlayerHelmet() {
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		gear.put(Slot.WEAPON, byName("zombie axe"));
		Result bare = new Calc().calculate(request(false), new Kit(gear));
		gear.put(Slot.HEAD, byName("slayer helmet (i)"));
		Result off = new Calc().calculate(request(false), new Kit(gear));
		Result on = new Calc().calculate(request(true), new Kit(gear));
		assertEquals(bare.getMaxHit(), off.getMaxHit(), "off task the helmet is a plain helmet");
		assertFalse(off.getCountedBonuses().toString().contains("slayer"), off.getCountedBonuses().toString());
		assertTrue(on.getMaxHit() > off.getMaxHit(), "test premise: on task it does count");
	}
}
