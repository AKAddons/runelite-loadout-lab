package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Monster;
import com.ll.data.Tables;
import com.ll.data.TeamDrains;
import com.ll.engine.Levels;
import com.ll.engine.Owned;
import com.ll.engine.Prayers;
import com.ll.engine.RequirementProfile;
import com.ll.engine.Style;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Teammate drains change the monster's Defence but not its id, version or
 * raid level - the InvocationCacheKeyTest lesson again: a drained row must
 * never be served the base row's cached answer, nor the other way round.
 */
class TeamDrainsCacheKeyTest {
	private static double meleeDps(Service service, Monster monster) throws Exception {
		CountDownLatch done = new CountDownLatch(1);
		AtomicReference<Map<Style, Service.Pick>> out = new AtomicReference<>();
		ServiceCalls.bestPerStyle(service, monster,
			Levels.MAXED, Levels.MAXED, Prayers.ALL,
			RequirementProfile.MAXED, Owned.EMPTY, 1,
			false, false, "", new EnumMap<>(Style.class), -1,
			com.ll.engine.Req.DEFAULT_RISK_BUDGET_GP,
			false, false, Collections.emptySet(), 0,
			Collections.emptyMap(), null, Collections.emptySet(),
			r -> {
				out.set(r);
				done.countDown();
			});
		assertTrue(done.await(120, TimeUnit.SECONDS), "compute timed out");
		return out.get().get(Style.MELEE).overallBest.getDps();
	}

	@Test
	@DisplayName("two warhammer hits raise the dps, and neither answer is served from the other's cache")
	void drainedAndBaseRowsCacheApart() throws Exception {
		Tables data = new DataService().load();
		Monster graardor = data.searchMonsters("general graardor", 1).get(0);
		Monster drained = TeamDrains.apply(graardor, "dwh:2");
		Service service = new Service(data);
		try {
			double base = meleeDps(service, graardor);
			double lowered = meleeDps(service, drained);
			assertTrue(lowered > base, "a lower Defence must raise the dps: " + base + " -> " + lowered);
			assertEquals(base, meleeDps(service, graardor), 1e-9, "the base row still gets its own answer");
		} finally {
			service.shutdown();
		}
	}
}
