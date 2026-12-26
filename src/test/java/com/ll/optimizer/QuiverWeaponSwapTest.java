package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Mob;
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
 * Field report 2026-12-22 (a twisted bow and Dizana's quiver, Phantom Muspah:
 * "it's always showing me that blowpipe/knives/bowfa is better at content it
 * is not better than TBOW", and after the update "same issue (at least with
 * Muspah)"). The search found the bow, moved its dragon arrows into the
 * quiver, then tried other weapons on that set - and the calculator added the
 * quiver's arrows to a blowpipe, a crystal bow and thrown knives, none of
 * which can fire them. The blowpipe came out at 9.02 DPS against the bow's
 * 8.90 and took the card.
 */
class QuiverWeaponSwapTest {
	private static Tables data;
	private static final String[] BANK = {"twisted bow", "dragon arrow", "toxic blowpipe", "dragon dart", "bow of faerdhinen",
		"dragon knife", "crystal helm", "crystal body", "crystal legs", "masori mask (f)", "masori body (f)", "masori chaps (f)",
		"necklace of anguish", "zaryte vambraces", "pegasian boots", "venator ring", "dizana's quiver", "rada's blessing 4"};

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Result ranged(String form, int swaps) throws Exception {
		Map<Integer, Integer> bank = new HashMap<>();
		for (String name : BANK) {
			long rows = data.getGearItems().stream().filter(g -> g.getNorm().equals(name)).peek(g -> bank.put(g.getId(), 5000)).count();
			assertTrue(rows > 0, "corpus is missing " + name);
		}
		Mob muspah = data.searchMonsters("phantom muspah", 10).stream().filter(m -> form.equals(m.getVersion())).findFirst().orElseThrow();
		Service service = new Service(data);
		try {
			CountDownLatch done = new CountDownLatch(1);
			AtomicReference<Map<Style, Service.Pick>> out = new AtomicReference<>();
			ComputeParams p = new ComputeParams();
			p.maxSwaps = swaps;
			service.bestPerStyle(muspah, Levels.MAXED, Levels.MAXED, Prayers.ALL, Profile.MAXED,
				new Owned(data.canonicalizeOwned(bank), true), 1, p, Collections.emptyMap(), Collections.emptySet(),
				Collections.emptyMap(), null, 0, Collections.<Integer>emptySet(), result -> {
					out.set(result);
					done.countDown();
				});
			assertTrue(done.await(300, TimeUnit.SECONDS));
			return out.get().get(Style.RANGED).owned.get(0);
		} finally {
			service.shutdown();
		}
	}

	@Test
	@DisplayName("Phantom Muspah with a quiver of dragon arrows: the twisted bow is the ranged pick, not the blowpipe")
	void theBowKeepsTheCard() throws Exception {
		Result yours = ranged("Ranged", 4);
		assertEquals("Twisted bow", yours.getKit().weapon().getName(), "picked at " + yours.getDps() + ": " + yours.getKit().items());
	}

	@Test
	@DisplayName("the same with the default single swap and on the shielded form")
	void theBowKeepsTheCardOnDefaults() throws Exception {
		assertEquals("Twisted bow", ranged("Ranged", 1).getKit().weapon().getName());
		assertEquals("Twisted bow", ranged("Shielded", 4).getKit().weapon().getName());
	}
}
