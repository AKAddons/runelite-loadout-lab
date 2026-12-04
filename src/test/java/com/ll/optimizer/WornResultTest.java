package com.ll.optimizer;

import com.ll.data.DataService;
import com.ll.data.Gear;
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
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

// The Worn card scores the gear you have on under the Yours side's own
// request, so Worn and Yours differ only by the gear.
@DisplayName("the Worn card")
class WornResultTest {
	static Tables data;
	static Service service;
	static Map<Style, Service.Pick> picks;

	@BeforeAll
	static void compute() throws Exception {
		data = new DataService().load();
		Mob giant = data.searchMonsters("fire giant", 1).get(0);
		Map<Integer, Integer> owned = new HashMap<>();
		owned.put(4151, 1); // abyssal whip - the Yours pick
		owned.put(1333, 1); // rune scimitar - what is worn
		service = new Service(data);
		AtomicReference<Map<Style, Service.Pick>> got = new AtomicReference<>();
		CountDownLatch done = new CountDownLatch(1);
		ServiceCalls.bestPerStyle(service, giant, Levels.MAXED, Levels.MAXED, Prayers.ALL, Profile.MAXED,
			new Owned(owned, true), owned.hashCode(), false, false, "", Collections.emptySet(), -1,
			Req.RISK_GP, false, Collections.emptySet(), 0, results -> {
				got.set(results);
				done.countDown();
			});
		assertTrue(done.await(120, TimeUnit.SECONDS));
		picks = got.get();
	}

	@AfterAll
	static void shutdown() {
		service.shutdown();
	}

	static Kit wielding(int id) {
		Map<Slot, Gear> kit = new EnumMap<>(Slot.class);
		kit.put(Slot.WEAPON, data.getGear(id));
		return new Kit(kit);
	}

	@Test
	@DisplayName("wearing the Yours set reproduces the Yours dps")
	void yoursSetMatchesYours() {
		Service.Pick melee = picks.get(Style.MELEE);
		Result yours = melee.owned.get(0);
		assertEquals(yours.dps, service.wornResult(melee, yours.kit).dps, 1e-9);
	}

	@Test
	@DisplayName("a worn rune scimitar scores below the whip set")
	void weakerGearScoresLower() {
		Service.Pick melee = picks.get(Style.MELEE);
		Result worn = service.wornResult(melee, wielding(1333));
		assertEquals(1333, worn.kit.weapon().id);
		assertTrue(worn.dps > 0 && worn.dps < melee.owned.get(0).dps);
	}

	@Test
	@DisplayName("nothing worn gives no Worn result")
	void noWornKit() {
		assertNull(service.wornResult(picks.get(Style.MELEE), null));
	}

	@Test
	@DisplayName("a worn weapon gives no result in a style it cannot attack in")
	void weaponCannotAttackInStyle() {
		Kit trident = wielding(11905); // Trident of the seas - magic only
		assertNull(service.wornResult(picks.get(Style.MELEE), trident));
		assertNull(service.wornResult(picks.get(Style.RANGED), trident));
		Kit scimitar = wielding(1333);
		assertNull(service.wornResult(picks.get(Style.RANGED), scimitar));
		assertNull(service.wornResult(picks.get(Style.MAGIC), scimitar));
	}

	@Test
	@DisplayName("the Worn view hides styles with no Worn result, and changes nothing when none has one")
	void wornSeatHidesOtherStyles() {
		Map<Style, Service.Pick> mine = new EnumMap<>(picks);
		mine.values().forEach(pick -> pick.worn = null);
		assertSame(mine, Service.Pick.wornSeat(mine));
		Service.Pick melee = mine.get(Style.MELEE);
		try {
			melee.worn = service.wornResult(melee, wielding(1333));
			Map<Style, Service.Pick> seat = Service.Pick.wornSeat(mine);
			assertEquals(Set.of(Style.MELEE), seat.keySet());
			assertSame(melee.worn, seat.get(Style.MELEE).owned.get(0));
		} finally {
			melee.worn = null;
		}
	}

	@Test
	@DisplayName("the Worn card carries what the boss does back to the worn set, for its kill time")
	void wornViewCarriesIncoming() {
		Service.Pick melee = picks.get(Style.MELEE);
		Result yours = melee.owned.get(0);
		try {
			melee.worn = service.wornResult(melee, yours.kit);
			Service.Pick view = melee.wornView();
			assertNotNull(view.incoming);
			assertEquals(melee.incoming.tot, view.incoming.tot, 1e-9);
			assertEquals(melee.incoming.healing, view.incoming.healing, 1e-9);
		} finally {
			melee.worn = null;
		}
	}
}
