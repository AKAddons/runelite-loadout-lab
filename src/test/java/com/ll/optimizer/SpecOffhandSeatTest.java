package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Tables;
import com.ll.data.MonsterGroups;
import com.ll.data.Mob;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Field report 2026-11-25: "Calcing ToA, if I turn spec weapon on, max
 * switches, it removes all melee gear ... i.e. ignoring dragon boots". Three
 * full sets do not fit 16 switches, so pieces fall off either way - but the
 * dragon dagger's seat was charged TWO switches (the dagger and the dragon
 * defender it is swung with) while the kit already carried that defender for
 * the melee set, so one switch sat empty and one more piece fell off.
 */
class SpecOffhandSeatTest {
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

	private static Map<Integer, Integer> bank() {
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : new String[]{"osmumten's fang", "dragon defender", "helm of neitiznot", "bandos chestplate",
			"bandos tassets", "amulet of fury", "barrows gloves", "dragon boots", "berserker ring (i)", "fire cape",
			"bow of faerdhinen", "crystal helm", "crystal body", "crystal legs", "necklace of anguish", "ranger boots",
			"archers ring (i)", "ava's assembler", "trident of the swamp", "ahrim's hood", "ahrim's robetop",
			"ahrim's robeskirt", "occult necklace", "tormented bracelet", "infinity boots", "imbued saradomin cape",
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

	// Everything the trip carries beyond what Akkha's melee set wears.
	private static List<String> carried(boolean spec) throws Exception {
		Map<Integer, Integer> owned = bank();
		ComputeParams p = new ComputeParams();
		p.specWeapon = spec;
		p.maxSwaps = 16;
		CountDownLatch done = new CountDownLatch(1);
		AtomicReference<Service.RosterResult> out = new AtomicReference<>();
		service.bestPerStyleAcross(toa.getMobs(), Levels.MAXED, Levels.MAXED, Prayers.ALL,
			Profile.MAXED, new Owned(owned, true), owned.hashCode(), p, Map.of(), Set.of(), Map.of(), Map.of(),
			Map.of(), Map.of(), Map.of(), Set.of(), roster -> {
				out.set(roster);
				done.countDown();
			});
		assertTrue(done.await(180, TimeUnit.SECONDS), "roster compute timed out");
		for (int j = 0; j < toa.getMobs().size(); j++) {
			Mob mob = toa.getMobs().get(j);
			if (!mob.getName().equals("Akkha") || !mob.label().contains("Melee only")) continue;
			List<String> names = new ArrayList<>();
			for (Gear g : out.get().pm.get(j).get(Style.MELEE).bench) names.add(g.getName());
			return names;
		}
		throw new AssertionError("no Akkha (Melee only)");
	}

	@Test
	@DisplayName("ToA at 16 switches with the spec on: the dagger takes one switch, and the defender the kit already carries is not paid for a second time")
	void theSpecsOffhandIsNotPaidTwice() throws Exception {
		List<String> off = carried(false);
		List<String> on = carried(true);
		assertEquals(16, off.size(), "three sets do not fit: the budget is full without a spec - " + off);
		assertTrue(on.contains("Dragon dagger"), "the dagger is carried: " + on);
		assertEquals(new HashSet<>(on).size(), on.size(), "nothing is listed twice: " + on);
		assertEquals(16, on.size(), "every switch is used: " + on);
	}
}
