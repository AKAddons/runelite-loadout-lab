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
import com.ll.engine.Style;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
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

/**
 * Andrew 2026-12-09, asked whether Worn should pick out of the inventory:
 * "Switches on other tabs". On a tab the worn weapon cannot attack in, the
 * Worn card is the worn gear with the carried switches for that style put
 * on. On the worn weapon's own tab it stays exactly what is equipped.
 */
@DisplayName("the Worn card's carried switches")
class WornSwitchTest {
	static Tables data;
	static Service service;
	static Map<Style, Service.Pick> picks;

	static int id(String name) {
		for (Gear gear : data.getGearItems()) {
			if (gear.getNorm().equals(name) && gear.isStandardGear()) {
				return gear.getId();
			}
		}
		throw new AssertionError("no " + name);
	}

	static Gear gear(String name) {
		return data.getGear(id(name));
	}

	@BeforeAll
	static void compute() throws Exception {
		data = new DataService().load();
		Mob giant = data.searchMonsters("fire giant", 1).get(0);
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : new String[]{"abyssal whip", "rune scimitar", "rune crossbow", "runite bolts",
			"magic shortbow", "rune arrow", "trident of the seas"}) {
			owned.put(id(name), 1);
		}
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

	/** A rune scimitar and platebody on, plus whatever else is named. */
	static Kit wearing(String... more) {
		Map<Slot, Gear> kit = new EnumMap<>(Slot.class);
		for (String name : more) {
			kit.put(gear(name).slot, gear(name));
		}
		kit.put(Slot.WEAPON, gear("rune scimitar"));
		kit.put(Slot.BODY, gear("rune platebody"));
		return new Kit(kit);
	}

	static List<Gear> carrying(String... names) {
		List<Gear> out = new ArrayList<>();
		for (String name : names) {
			out.add(gear(name));
		}
		return out;
	}

	static Service.Pick worn(Style style, Kit kit, List<Gear> carried) {
		Service.Pick pick = picks.get(style);
		service.wear(pick, kit, carried);
		return pick;
	}

	static int idOf(Service.Pick pick, Slot slot) {
		Gear item = pick.worn.kit.get(slot);
		return item == null ? -1 : item.id;
	}

	@Test
	@DisplayName("a carried crossbow and its bolts make the Ranged tab's Worn card, over the armour still on")
	void rangedSwitch() {
		Service.Pick ranged = worn(Style.RANGED, wearing(), carrying("rune crossbow", "runite bolts"));
		assertNotNull(ranged.worn, "the Ranged tab has a Worn card now");
		assertEquals(id("rune crossbow"), idOf(ranged, Slot.WEAPON));
		assertEquals(id("runite bolts"), idOf(ranged, Slot.AMMO));
		assertEquals(id("rune platebody"), idOf(ranged, Slot.BODY), "what is on and not replaced stays on");
		assertTrue(ranged.worn.dps > 0);
		assertEquals(Set.of(id("rune crossbow"), id("runite bolts")), ids(ranged.switches));
	}

	static Set<Integer> ids(List<Gear> items) {
		Set<Integer> out = new java.util.HashSet<>();
		items.forEach(item -> out.add(item.id));
		return out;
	}

	@Test
	@DisplayName("on the worn weapon's own tab the card is exactly what is equipped, whatever is carried")
	void ownTabIsUntouched() {
		Service.Pick melee = worn(Style.MELEE, wearing(), carrying("abyssal whip", "rune crossbow", "runite bolts"));
		assertEquals(id("rune scimitar"), idOf(melee, Slot.WEAPON), "the better whip in the inventory is not put on");
		assertEquals(-1, idOf(melee, Slot.AMMO));
		assertTrue(melee.switches.isEmpty());
	}

	@Test
	@DisplayName("a two-handed switch takes the worn shield off")
	void twoHandedSwitchDropsTheShield() {
		Service.Pick ranged = worn(Style.RANGED, wearing("rune kiteshield"), carrying("magic shortbow", "rune arrow"));
		assertEquals(id("magic shortbow"), idOf(ranged, Slot.WEAPON));
		assertEquals(id("rune arrow"), idOf(ranged, Slot.AMMO));
		assertEquals(-1, idOf(ranged, Slot.SHIELD));
	}

	@Test
	@DisplayName("with two weapons carried the better finished set wins: a bow with no arrows loses to a crossbow with bolts")
	void bestFinishedSetWins() {
		Service.Pick ranged = worn(Style.RANGED, wearing(), carrying("magic shortbow", "rune crossbow", "runite bolts"));
		assertEquals(id("rune crossbow"), idOf(ranged, Slot.WEAPON));
		assertEquals(id("runite bolts"), idOf(ranged, Slot.AMMO));
	}

	@Test
	@DisplayName("a carried trident makes the Magic tab's Worn card")
	void magicSwitch() {
		Service.Pick magic = worn(Style.MAGIC, wearing(), carrying("trident of the seas", "rune crossbow"));
		assertNotNull(magic.worn);
		assertEquals(id("trident of the seas"), idOf(magic, Slot.WEAPON));
		assertEquals(Set.of(id("trident of the seas")), ids(magic.switches));
	}

	@Test
	@DisplayName("no weapon for the style carried, or nothing worn: no Worn card on that tab, as before")
	void nothingToSwitchTo() {
		assertNull(worn(Style.RANGED, wearing(), carrying("abyssal whip", "runite bolts")).worn);
		assertNull(worn(Style.RANGED, wearing(), List.of()).worn);
		assertNull(worn(Style.RANGED, null, carrying("rune crossbow", "runite bolts")).worn);
		assertTrue(picks.get(Style.RANGED).switches.isEmpty());
	}

	@Test
	@DisplayName("the switch card lists what came from the inventory in its Inventory row, and says so on hover")
	void viewListsTheSwitches() {
		Service.Pick ranged = worn(Style.RANGED, wearing(), carrying("rune crossbow", "runite bolts"));
		Service.Pick melee = worn(Style.MELEE, wearing(), carrying("rune crossbow", "runite bolts"));
		try {
			Service.Pick view = ranged.wornView();
			assertEquals(Set.of(id("rune crossbow"), id("runite bolts")), ids(view.bench));
			assertEquals("carried: put on for this style", view.swapNotes.get(id("rune crossbow")));
			assertTrue(melee.wornView().bench.isEmpty(), "nothing swapped on the worn weapon's tab");
			Map<Style, Service.Pick> seat = Service.Pick.wornSeat(picks);
			assertTrue(seat.containsKey(Style.RANGED) && seat.containsKey(Style.MELEE));
		} finally {
			ranged.worn = null;
			melee.worn = null;
		}
	}
}
