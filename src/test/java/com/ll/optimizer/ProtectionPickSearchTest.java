package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Mob;
import com.ll.data.Tables;
import com.ll.engine.ComputeParams;
import com.ll.engine.Levels;
import com.ll.engine.Owned;
import com.ll.engine.Prayers;
import com.ll.engine.Profile;
import com.ll.engine.Style;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Andrew 2026-12-09: "i can set my offensive prayer to none but i can't set
 * my defensive prayer to none". A whole search under the pick: the card's
 * damage taken and the defensive modes both drop the protection prayer.
 * The aberrant spectre has one magic attack, prayed off entirely until then.
 */
class ProtectionPickSearchTest {
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Service.Pick run(boolean noProtect, Service.OptimizeMode mode) throws Exception {
		Mob monster = data.searchMonsters("aberrant spectre", 1).get(0);
		Service service = new Service(data);
		try {
			CountDownLatch done = new CountDownLatch(1);
			AtomicReference<Map<Style, Service.Pick>> out = new AtomicReference<>();
			ComputeParams p = new ComputeParams();
			p.specWeapon = false;
			p.upgradeBudgetGp = 2_000_000_000;
			p.optimizeMode = mode.name();
			p.noProtect = noProtect;
			service.bestPerStyle(monster, Levels.MAXED, Levels.MAXED, Prayers.ALL,
				Profile.MAXED, Owned.EMPTY, 1, p,
				Collections.emptyMap(), Collections.emptySet(), Collections.emptyMap(), null, 0,
				Collections.<Integer>emptySet(), result -> {
					out.set(result);
					done.countDown();
				});
			assertTrue(done.await(300, TimeUnit.SECONDS), "compute finished");
			return out.get().get(Style.MELEE);
		} finally {
			service.shutdown();
		}
	}

	@Test
	@DisplayName("the card's damage taken is the unprotected number once None is picked, for your set and the game's")
	void cardShowsTheUnprotectedNumber() throws Exception {
		Service.Pick auto = run(false, Service.OptimizeMode.MAX_DPS);
		Service.Pick none = run(true, Service.OptimizeMode.MAX_DPS);
		assertEquals("Protect from Magic", auto.incoming.protectPrayer);
		assertEquals(0, auto.incoming.tot, 1e-9, "prayed off entirely");
		assertFalse(auto.incoming.off);
		for (com.ll.engine.Incoming.Taken taken : new com.ll.engine.Incoming.Taken[]{none.incoming, none.gameIncoming}) {
			assertNull(taken.protectPrayer);
			assertTrue(taken.off);
			assertTrue(taken.tot > 0, "the spectre's magic lands");
			assertEquals(taken.unprayed, taken.tot, 1e-9);
		}
		assertEquals(auto.owned.get(0).getDps(), none.owned.get(0).getDps(), 1e-9, "Max DPS wears the same set");
	}

	@Test
	@DisplayName("Tanky has a trade to make once the prayer is off: it takes less than the Max DPS set")
	void tankyTradesOnceThePrayerIsOff() throws Exception {
		Service.Pick prayed = run(false, Service.OptimizeMode.TANKY);
		assertNotNull(prayed.modeTrade.reason, "with the prayer up there is nothing to trade for");
		Service.Pick max = run(true, Service.OptimizeMode.MAX_DPS);
		Service.Pick tanky = run(true, Service.OptimizeMode.TANKY);
		assertNotNull(tanky.modeTrade);
		assertNull(tanky.modeTrade.reason, "a real trade");
		assertTrue(tanky.incoming.tot < max.incoming.tot - 1e-6, max.incoming.tot + " -> " + tanky.incoming.tot);
	}
}
