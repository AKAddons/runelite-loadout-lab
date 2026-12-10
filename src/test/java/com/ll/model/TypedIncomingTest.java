package com.ll.model;

import com.ll.data.DataService;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import com.ll.engine.Incoming;
import com.ll.engine.Kit;
import com.ll.engine.Levels;
import com.ll.engine.Owned;
import com.ll.engine.Prayers;
import com.ll.engine.Profile;
import com.ll.engine.Style;
import com.ll.optimizer.Service;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ADR-0010, stage 1 (Andrew 2026-12-09, for 0.11.0: "a more permanent
 * solution to requiring slim passes"). The page stops copying a search
 * result into string-keyed maps for a renderer that lives in the same
 * plugin: a card's damage-taken node is the search's own result. What
 * the Companion contract gave for free has to hold another way - an
 * unchanged page must still not republish, so a typed node carries value
 * equality.
 */
class TypedIncomingTest {
	private static final Kit NAKED = new Kit(new EnumMap<>(Slot.class));
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Service.Pick meleeAt(String name) throws Exception {
		Mob mob = data.searchMonsters(name, 1).get(0);
		Service service = new Service(data);
		try {
			CountDownLatch done = new CountDownLatch(1);
			AtomicReference<Map<Style, Service.Pick>> out = new AtomicReference<>();
			com.ll.engine.ComputeParams p = new com.ll.engine.ComputeParams();
			p.upgradeBudgetGp = 2_000_000_000;
			service.bestPerStyle(mob, Levels.MAXED, Levels.MAXED, Prayers.ALL,
				Profile.MAXED, Owned.EMPTY, 1, p,
				Collections.emptyMap(), Collections.emptySet(), Collections.emptyMap(), null, 0,
				Collections.<Integer>emptySet(), result -> {
					out.set(result);
					done.countDown();
				});
			assertTrue(done.await(120, TimeUnit.SECONDS), "compute finished");
			return out.get().get(Style.MELEE);
		} finally {
			service.shutdown();
		}
	}

	@Test
	@DisplayName("a card's damage-taken node is the search's own result on each side, not a copy of it")
	void theCardCarriesTheResult() throws Exception {
		Service.Pick pick = meleeAt("general graardor");
		assertNotNull(pick.incoming);
		Map<String, Object> yours = RenderModel.card(pick, false, -1, id -> true, Collections.emptySet());
		Map<String, Object> bis = RenderModel.card(pick, true, -1, id -> true, Collections.emptySet());
		assertSame(pick.incoming, yours.get("incoming"));
		assertSame(pick.gameIncoming, bis.get("incoming"));
	}

	@Test
	@DisplayName("two damage-taken results with the same numbers are equal, and a different answer is not")
	void resultsCompareByValue() {
		Mob graardor = data.searchMonsters("general graardor", 1).get(0);
		Incoming.Taken once = Incoming.calculate(graardor, NAKED, 99, 99, 0, 99);
		Incoming.Taken again = Incoming.calculate(graardor, NAKED, 99, 99, 0, 99);
		assertNotSame(once, again);
		assertEquals(once, again);
		assertEquals(once.hashCode(), again.hashCode());
		assertNotEquals(once, Incoming.calculate(graardor, NAKED, 99, 99, 0, -1), "no protection prayer is another answer");
	}

	@Test
	@DisplayName("a page that lands the same answer again does not republish, typed node and all")
	void anUnchangedPageDoesNotRepublish() {
		Mob graardor = data.searchMonsters("general graardor", 1).get(0);
		CompanionLink link = new CompanionLink();
		int[] published = new int[1];
		link.setPageListener(() -> published[0]++);
		for (int prayer : new int[]{99, 99, -1}) {
			Map<String, Object> card = new LinkedHashMap<>();
			card.put("incoming", Incoming.calculate(graardor, NAKED, 99, 99, 0, prayer));
			link.publishPage(RenderModel.page(List.of(card)));
		}
		assertEquals(2, published[0], "the second page equals the first; the third differs");
	}
}
