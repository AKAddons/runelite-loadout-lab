package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import com.ll.engine.ComputeParams;
import com.ll.engine.Levels;
import com.ll.engine.Owned;
import com.ll.engine.Prayers;
import com.ll.engine.Profile;
import com.ll.engine.Result;
import com.ll.engine.Style;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-11-27 (Cerberus on task, a twisted bow and Dizana's
 * quiver): "I can get the wiki calc to show the 13.01 for melee, but the
 * ranged setup shows 12.17 instead of the 14.61 ... if I click the BiS
 * button, it shows BiS ranged is 12.51". With the seeking dragon arrows in
 * the quiver and a blessing in the ammo slot, the slot's strip tried the
 * bank's broad arrows there, the calculator counted both stacks of arrows
 * (max hit 101 where the wiki says 84), and the set adopted the step - so
 * your own gear out-damaged the best in the game.
 */
class QuiverStripTest {
	private static Tables data;
	private static final String[] BANK = {"twisted bow", "seeking dragon arrow", "slayer helmet (i)", "necklace of anguish",
		"masori body (f)", "masori chaps (f)", "zaryte vambraces", "pegasian boots", "venator ring", "blessed dizana's quiver",
		"rada's blessing 4", "broad arrows", "adamant arrow"};

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Service.Pick ranged() throws Exception {
		Map<Integer, Integer> bank = new HashMap<>();
		for (String name : BANK) {
			bank.put(data.getGearItems().stream()
				.filter(g -> g.getNorm().equals(name) && g.isStandardGear() && !data.isVariant(g.getId()))
				.findFirst().orElseThrow(() -> new AssertionError("corpus is missing " + name)).getId(), 1);
		}
		Mob cerberus = data.searchMonsters("cerberus", 1).get(0);
		// 99 Ranged under a ranging potion.
		Levels live = new Levels(99, 99, 99, 112, 99, 99, 99);
		Service service = new Service(data);
		try {
			CountDownLatch done = new CountDownLatch(1);
			AtomicReference<Map<Style, Service.Pick>> out = new AtomicReference<>();
			ComputeParams p = new ComputeParams();
			p.specWeapon = false;
			p.onTask = true;
			p.maxSwaps = 16;
			service.bestPerStyle(cerberus, Levels.MAXED, live, Prayers.ALL, Profile.MAXED,
				new Owned(data.canonicalizeOwned(bank), true), 1, p, Collections.emptyMap(), Collections.emptySet(),
				Collections.emptyMap(), null, 0, Collections.<Integer>emptySet(), result -> {
					out.set(result);
					done.countDown();
				});
			assertTrue(done.await(300, TimeUnit.SECONDS));
			return out.get().get(Style.RANGED);
		} finally {
			service.shutdown();
		}
	}

	@Test
	@DisplayName("Cerberus with the arrows in the quiver: Yours hits 84 like the wiki, and never out-damages the game's best")
	void yoursMatchesTheWiki() throws Exception {
		Service.Pick pick = ranged();
		Result yours = pick.owned.get(0);
		assertEquals(84, yours.getMaxHit(), "one stack of arrows fires: " + yours.getKit().items());
		assertEquals(12.19, yours.getDps(), 0.005);
		assertTrue(yours.getDps() <= pick.overall.getDps() + 1e-9,
			"yours " + yours.getDps() + " vs the game's best " + pick.overall.getDps());
		assertEquals("Seeking dragon arrow", yours.getKit().getQuiverAmmo().getName());
		Gear slot = yours.getKit().get(Slot.AMMO);
		assertEquals("Rada's blessing 4", slot == null ? null : slot.getName(), "the freed slot keeps its blessing");
	}

	@Test
	@DisplayName("no arrow is a step up from the blessing in the ammo slot's strip")
	void noArrowIsAStepUp() throws Exception {
		Service.Ladder ladder = ranged().ladder.get(Slot.AMMO);
		if (ladder == null) return;
		for (Service.Step rung : ladder.up) {
			assertEquals(0, rung.item.getBonuses().getRangedStrength(), rung.item.getName() + " offered as a step up");
		}
		for (Service.Step rung : ladder.upMore) {
			assertEquals(0, rung.item.getBonuses().getRangedStrength(), rung.item.getName() + " offered as a step up");
		}
	}
}
