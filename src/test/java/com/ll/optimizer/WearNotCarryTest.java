package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Tables;
import com.ll.data.MonsterGroups;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.engine.Style;
import com.ll.engine.ComputeParams;
import com.ll.engine.Owned;
import com.ll.engine.Levels;
import com.ll.engine.Prayers;
import com.ll.engine.Profile;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Field report 2026-11-25: "it removes all melee gear ... i.e. ignoring dragon
 * boots in favor of rogue boots" - Andrew: "the broader issue was that it was
 * suggesting rogue boots which have zero stats". With no magic or ranged boots
 * owned, the magic set the kit is built on wore the rogue boots (dragon boots
 * cost a mage 3 magic attack), so the dragon boots had to pay for a switch of
 * their own, and under 14 switches they were left at the bank. Worn by every
 * set in place of the rogue boots - a piece that adds nothing to its own set -
 * they cost no switch at all.
 */
class WearNotCarryTest {
	private static Tables data;
	private static Service service;
	private static MonsterGroups.MonsterGroup toa;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		service = new Service(data);
		toa = MonsterGroups.load(data).stream()
			.filter(g -> g.getName().equals("Tombs of Amascut")).findFirst().orElseThrow();
	}

	@AfterAll
	static void stop() {
		service.shutdown();
	}

	// A tribrid bank whose only boots are dragon boots and rogue boots.
	private static Map<Integer, Integer> bank() {
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : new String[]{"osmumten's fang", "dragon defender", "helm of neitiznot", "bandos chestplate",
			"bandos tassets", "amulet of fury", "barrows gloves", "dragon boots", "berserker ring (i)", "fire cape",
			"bow of faerdhinen", "crystal helm", "crystal body", "crystal legs", "necklace of anguish", "rogue boots",
			"archers ring (i)", "ava's assembler", "trident of the swamp", "ahrim's hood", "ahrim's robetop",
			"ahrim's robeskirt", "occult necklace", "tormented bracelet", "imbued saradomin cape",
			"seers ring (i)", "book of the dead", "bandos godsword", "dragon dagger"}) {
			int id = data.getGearItems().stream()
				.filter(g -> g.getNorm().equals(name) && g.isStandardGear() && !data.isVariant(g.getId()))
				.findFirst().orElseThrow(() -> new AssertionError("corpus is missing " + name)).getId();
			owned.put(id, 1);
		}
		for (int rune : new int[]{554, 555, 556, 557, 560, 565, 566, 21880}) {
			owned.put(rune, 10000);
		}
		return owned;
	}

	private static Service.RosterResult roster(int switches) throws Exception {
		Map<Integer, Integer> owned = bank();
		ComputeParams p = new ComputeParams();
		p.specWeapon = false;
		p.maxSwaps = switches;
		CountDownLatch done = new CountDownLatch(1);
		AtomicReference<Service.RosterResult> out = new AtomicReference<>();
		service.bestPerStyleAcross(toa.getMobs(), Levels.MAXED, Levels.MAXED, Prayers.ALL,
			Profile.MAXED, new Owned(owned, true), owned.hashCode(), p, Map.of(), Set.of(), Map.of(), Map.of(),
			Map.of(), Map.of(), Map.of(), Set.of(), roster -> {
				out.set(roster);
				done.countDown();
			});
		assertTrue(done.await(180, TimeUnit.SECONDS), "roster compute timed out");
		return out.get();
	}

	// Akkha's melee card: what it wears, then what it carries.
	private static List<List<String>> akkhaMelee(Service.RosterResult roster) {
		for (int j = 0; j < toa.getMobs().size(); j++) {
			Mob mob = toa.getMobs().get(j);
			if (!mob.getName().equals("Akkha") || !mob.label().contains("Melee only")) continue;
			var pick = roster.pm.get(j).get(Style.MELEE);
			List<String> worn = new ArrayList<>(), carried = new ArrayList<>();
			for (Gear g : pick.owned.get(0).getKit().items()) worn.add(g.getName());
			for (Gear g : pick.bench) carried.add(g.getName());
			return List.of(worn, carried);
		}
		throw new AssertionError("no Akkha (Melee only)");
	}

	@Test
	@DisplayName("ToA at 12 switches: every set wears the dragon boots and the rogue boots stay in the bank")
	void aPieceEverySetCanWearCostsNoSwitch() throws Exception {
		Service.RosterResult roster = roster(12);
		List<List<String>> akkha = akkhaMelee(roster);
		assertFalse(akkha.get(1).contains("Rogue boots"), "no switch is spent on boots with no stats: " + akkha.get(1));
		assertFalse(akkha.get(1).contains("Dragon boots"), "nor on boots every set wears: " + akkha.get(1));
		for (int j = 0; j < toa.getMobs().size(); j++) {
			for (var pick : roster.pm.get(j).values()) {
				if (pick == null || !pick.okb || pick.owned == null || pick.owned.isEmpty() || pick.owned.get(0) == null) continue;
				Gear feet = pick.owned.get(0).getKit().get(Slot.FEET);
				assertEquals("Dragon boots", feet == null ? null : feet.getName(), toa.getMobs().get(j).label());
			}
		}
	}

	@Test
	@DisplayName("ToA at 6 switches: with no room for a boot switch the melee set still wears dragon boots, not the rogue boots")
	void aTightBudgetStillWearsTheRealBoots() throws Exception {
		List<List<String>> akkha = akkhaMelee(roster(6));
		assertTrue(akkha.get(0).contains("Dragon boots"), "melee wears its boots: " + akkha.get(0));
		assertFalse(akkha.get(1).contains("Rogue boots"), "the rogue boots stay in the bank: " + akkha.get(1));
	}
}
