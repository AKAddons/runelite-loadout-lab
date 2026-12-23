package com.ll.model;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Tables;
import com.ll.engine.ComputeParams;
import com.ll.engine.Levels;
import com.ll.engine.Owned;
import com.ll.engine.Prayers;
import com.ll.engine.Profile;
import com.ll.engine.Style;
import com.ll.optimizer.Service;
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
 * Field report 2026-12-22 (an owned twisted bow never the pick): the whole
 * path from a bank with no arrows to the card node. The ranged pick carries
 * the bow the search left out for lack of ammunition, and the style node
 * names it for the card.
 */
class NoAmmoNoteTest {
	private static final String[] BANK = {"twisted bow", "toxic blowpipe", "bow of faerdhinen", "dragon dart",
		"crystal helm", "crystal body", "crystal legs", "masori mask (f)", "masori body (f)", "masori chaps (f)",
		"necklace of anguish", "abyssal whip", "dragon defender", "trident of the swamp"};
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Map<Integer, Integer> bank(String... extra) {
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : BANK) {
			put(owned, name, 1);
		}
		for (String name : extra) {
			put(owned, name, 5000);
		}
		return owned;
	}

	private static void put(Map<Integer, Integer> owned, String norm, int count) {
		int before = owned.size();
		for (Gear item : data.getGearItems()) {
			if (item.getNorm().equals(norm)) {
				owned.put(item.getId(), count);
			}
		}
		assertTrue(owned.size() > before, "corpus is missing: " + norm);
	}

	private static Map<Style, Service.Pick> compute(Map<Integer, Integer> owned) throws Exception {
		Mob mob = data.searchMonsters("zulrah", 1).get(0);
		CountDownLatch done = new CountDownLatch(1);
		AtomicReference<Map<Style, Service.Pick>> out = new AtomicReference<>();
		new Service(data).bestPerStyle(mob, Levels.MAXED, Levels.MAXED, Prayers.ALL,
			Profile.MAXED, new Owned(owned, true), 1, new ComputeParams(),
			Collections.emptyMap(), Collections.emptySet(), Collections.emptyMap(), null, 0,
			Collections.<Integer>emptySet(), result -> {
				out.set(result);
				done.countDown();
			});
		assertTrue(done.await(120, TimeUnit.SECONDS), "compute timed out");
		return out.get();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> node(Map<Style, Service.Pick> picks, String style) {
		Map<String, Object> styles = RenderModel.styles(picks, 0, id -> true, Collections.emptySet());
		return (Map<String, Object>) styles.get(style);
	}

	@Test
	@DisplayName("no arrows in the bank: the ranged pick and its card node name the twisted bow, the other styles name nothing")
	void theRangedCardNamesTheBow() throws Exception {
		Map<Style, Service.Pick> picks = compute(bank());
		Service.Pick ranged = picks.get(Style.RANGED);
		assertEquals("Twisted bow", ranged.noAmmo, "the pick must carry the bow left out");
		assertEquals("Twisted bow", node(picks, "ranged").get("noAmmo"));
		assertNull(picks.get(Style.MELEE).noAmmo);
		assertNull(node(picks, "melee").get("noAmmo"));
		assertNull(node(picks, "magic").get("noAmmo"));
	}

	@Test
	@DisplayName("dragon arrows in the bank: the twisted bow is worn and nothing is named")
	void arrowsOwnedNoNote() throws Exception {
		Map<Style, Service.Pick> picks = compute(bank("dragon arrow"));
		Service.Pick ranged = picks.get(Style.RANGED);
		assertEquals("twisted bow", ranged.owned.get(0).getKit().weapon().getNorm());
		assertNull(ranged.noAmmo);
		assertNull(node(picks, "ranged").get("noAmmo"));
	}
}
