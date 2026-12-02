package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import com.ll.engine.Kit;
import com.ll.engine.Levels;
import com.ll.engine.Owned;
import com.ll.engine.Prayers;
import com.ll.engine.Profile;
import com.ll.engine.Req;
import com.ll.engine.Result;
import com.ll.engine.Style;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assert;
import org.junit.Test;

// The Worn card scores the gear you have on under the Yours side's own
// request, so Worn and Yours differ only by the gear.
public class WornResultTest {
	@Test
	public void wornGearIsScoredUnderTheSameAssumptionsAsYours() throws Exception {
		Tables data = new DataService().load();
		Mob giant = data.searchMonsters("fire giant", 1).get(0);
		Map<Integer, Integer> owned = new HashMap<>();
		owned.put(4151, 1); // abyssal whip - the Yours pick
		owned.put(1333, 1); // rune scimitar - what is worn
		Service service = new Service(data);
		try {
			AtomicReference<Map<Style, Service.Pick>> got = new AtomicReference<>();
			CountDownLatch done = new CountDownLatch(1);
			ServiceCalls.bestPerStyle(service, giant, Levels.MAXED, Levels.MAXED, Prayers.ALL, Profile.MAXED,
				new Owned(owned, true), owned.hashCode(), false, false, "", Collections.emptySet(), -1,
				Req.RISK_GP, false, Collections.emptySet(), 0, results -> {
					got.set(results);
					done.countDown();
				});
			Assert.assertTrue(done.await(120, TimeUnit.SECONDS));
			Service.Pick melee = got.get().get(Style.MELEE);
			Result yours = melee.owned.get(0);

			Result same = service.wornResult(melee, yours.kit);
			Assert.assertEquals("wearing the Yours set reproduces Yours", yours.dps, same.dps, 1e-9);

			Map<Slot, com.ll.data.Gear> scim = new EnumMap<>(Slot.class);
			scim.put(Slot.WEAPON, data.getGear(1333));
			Result worn = service.wornResult(melee, new Kit(scim));
			Assert.assertEquals(1333, worn.kit.weapon().id);
			Assert.assertTrue("a bare scimitar is below the whip set", worn.dps > 0 && worn.dps < yours.dps);
		} finally {
			service.shutdown();
		}
	}
}
