package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Slot;
import com.ll.data.Tables;
import com.ll.data.Mob;
import java.util.EnumMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Dizana's quiver carries the arrows, freeing the ammo slot for a
 * blessing - the blowpipe treatment (field report 2026-08-07). Wiki
 * rule: with a non-ammunition item in the ammo slot, the quiver's
 * stored ammunition fires at full ranged strength.
 */
class QuiverAmmoTest {
	private static Tables data;
	private static Mob target;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		target = data.searchMonsters("general graardor", 1).get(0);
	}

	private static Gear byName(String norm) {
		for (Gear g : data.getGearItems()) {
			if (g.getNorm().equals(norm) && g.isStandardGear()) {
				return g;
			}
		}
		throw new AssertionError("corpus is missing: " + norm);
	}

	private static Req req() {
		return TestRequests.of(target, Style.RANGED, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			CandidateMode.ALL_STANDARD, true, false, Owned.EMPTY, 1);
	}

	private static Kit worn(String weapon, String ammo, String cape) {
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		gear.put(Slot.WEAPON, byName(weapon));
		if (ammo != null) {
			gear.put(Slot.AMMO, byName(ammo));
		}
		if (cape != null) {
			gear.put(Slot.CAPE, byName(cape));
		}
		return new Kit(gear);
	}

	@Test
	@DisplayName("the fill pass moves a bow's arrows into the quiver and frees the slot")
	void bowArrowsRelocate() {
		Req request = req();
		Kit start = worn("magic shortbow (i)", "amethyst arrow", "blessed dizana's quiver");
		Result base = new Calc().calculate(request, start);
		assertNotNull(base);

		Result filled = new Optimizer().fillDpsNeutralSlots(data, request, base);
		Gear carried = filled.getKit().getQuiverAmmo();
		assertNotNull(carried, "the arrows must ride the quiver");
		assertEquals("Amethyst arrow", carried.getName());
		Gear slot = filled.getKit().get(Slot.AMMO);
		assertTrue(slot == null || slot.getBonuses().getRangedStrength() == 0,
			"the freed slot holds a passive item (blessing), never firing ammo: "
				+ (slot == null ? "empty" : slot.label()));
		assertTrue(filled.getDps() >= base.getDps() - 1e-9,
			"the relocation is dps-neutral or better");
		assertTrue(filled.getMaxHit() >= base.getMaxHit(),
			"the arrows' ranged strength still counts from the quiver");
	}

	@Test
	@DisplayName("the roster relocation helper frees the ammo slot on its own")
	void rosterRelocationHelper() {
		// The roster path calls relocateQuiverAmmo (not the full sweep) on
		// each shown set (field report 2026-08-09: a roster BiS kept the
		// arrow in the ammo slot instead of Rada's). It relocates AND fills
		// the freed slot, exactly like the sweep's quiver branch, with no
		// other slot touched.
		Req request = req();
		Kit start = worn("magic shortbow (i)", "amethyst arrow", "blessed dizana's quiver");
		Result base = new Calc().calculate(request, start);
		assertNotNull(base);

		Result moved = new Optimizer().relocateQuiverAmmo(data, request, base);
		assertEquals("Amethyst arrow", moved.getKit().getQuiverAmmo().getName(),
			"the arrows must ride the quiver");
		Gear slot = moved.getKit().get(Slot.AMMO);
		assertTrue(slot == null || slot.getBonuses().getRangedStrength() == 0,
			"the freed slot holds a passive, never firing ammo: "
				+ (slot == null ? "empty" : slot.label()));
		assertTrue(moved.getDps() >= base.getDps() - 1e-9, "relocation is dps-neutral");
		assertTrue(moved.getMaxHit() >= base.getMaxHit(), "the quiver still fires the arrows");
	}

	@Test
	@DisplayName("the roster helper no-ops on a set without a relocatable quiver")
	void rosterRelocationNoOp() {
		Req request = req();
		Kit plain = worn("twisted bow", "dragon arrow", "ava's assembler");
		Result base = new Calc().calculate(request, plain);
		Result moved = new Optimizer().relocateQuiverAmmo(data, request, base);
		assertSame(base, moved, "no quiver, no change - same object back");
		assertNull(new Optimizer().relocateQuiverAmmo(data, request, null));
	}

	@Test
	@DisplayName("a re-show prices the relocated set identically")
	void reShowParity() {
		Req request = req();
		Kit start = worn("magic shortbow (i)", "amethyst arrow", "blessed dizana's quiver");
		Result base = new Calc().calculate(request, start);

		EnumMap<Slot, Gear> gear = new EnumMap<>(start.getGear());
		Gear arrows = gear.remove(Slot.AMMO);
		Kit relocated = Kit.adopting(gear).withQuiverAmmo(arrows);
		Result reShown = new Calc().calculate(request, relocated);
		assertNotNull(reShown);
		assertEquals(base.getDps(), reShown.getDps(), 1e-9,
			"quiver-carried arrows must price exactly like slot arrows");
		assertEquals(base.getMaxHit(), reShown.getMaxHit());
	}

	@Test
	@DisplayName("accuracy-bearing arrows keep their bonus from the quiver")
	void accuracyParity() {
		// Field report 2026-08-09: Seeking dragon arrows carry +20 ranged
		// ACCURACY; pricing only the strength made the relocation
		// dps-negative and the ammo slot never freed for a blessing. The
		// quiver's extra slot is worn equipment - full stats count.
		Req request = req();
		Kit start = worn("twisted bow", "seeking dragon arrow", "blessed dizana's quiver");
		Result base = new Calc().calculate(request, start);
		assertNotNull(base);

		EnumMap<Slot, Gear> gear = new EnumMap<>(start.getGear());
		Gear arrows = gear.remove(Slot.AMMO);
		Kit relocated = Kit.adopting(gear).withQuiverAmmo(arrows);
		Result reShown = new Calc().calculate(request, relocated);
		assertNotNull(reShown);
		assertEquals(base.getDps(), reShown.getDps(), 1e-9,
			"the +20 accuracy must survive the relocation");
		assertEquals(base.getAccuracy(), reShown.getAccuracy(), 1e-9);
	}

	@Test
	@DisplayName("arrows in the ammo slot fire in place of the quiver's: the two are never added together")
	void slotArrowsFireAlone() {
		// Field report 2026-11-27 (Cerberus, a twisted bow: "the ranged setup
		// shows 12.17 instead of the 14.61"): the slot strip tried broad arrows
		// in the ammo slot beside a quiver of seeking dragon arrows, both
		// counted - max hit 101 where one stack of arrows gives 84 - and the
		// set adopted the step. Arrows the bow can fire in the ammo slot are
		// the ones that fire; the quiver's stay in the quiver.
		Req request = req();
		Kit quiver = worn("twisted bow", null, "blessed dizana's quiver").withQuiverAmmo(byName("seeking dragon arrow"));
		Result carried = new Calc().calculate(request, quiver);
		Result both = new Calc().calculate(request, quiver.with(Slot.AMMO, byName("broad arrows")));
		Result broad = new Calc().calculate(request, worn("twisted bow", "broad arrows", "blessed dizana's quiver"));
		assertEquals(broad.getMaxHit(), both.getMaxHit(), "the slot's broad arrows fire alone");
		assertEquals(broad.getDps(), both.getDps(), 1e-9);
		assertTrue(both.getMaxHit() < carried.getMaxHit(), "weaker arrows in the slot are a step down, never up: "
			+ both.getMaxHit() + " vs " + carried.getMaxHit());
	}

	@Test
	@DisplayName("a blessing in the ammo slot costs the quiver's seeking arrows nothing: their minimum hit still counts")
	void blessingKeepsSeekingMinimumHit() {
		Req request = req();
		Kit quiver = worn("twisted bow", null, "blessed dizana's quiver").withQuiverAmmo(byName("seeking dragon arrow"));
		Result bare = new Calc().calculate(request, quiver);
		Result blessed = new Calc().calculate(request, quiver.with(Slot.AMMO, byName("rada's blessing 4")));
		assertEquals(bare.getDps(), blessed.getDps(), 1e-9, "the blessing is not what fires");
		assertTrue(blessed.countedBonuses.stream().anyMatch(line -> line.startsWith("seeking arrows")),
			"counted: " + blessed.countedBonuses);
	}

	@Test
	@DisplayName("a weapon that cannot fire the quiver's arrows gets nothing from them: blowpipe, crystal bow, knives")
	void arrowsCountOnlyForAWeaponThatFiresThem() {
		// Field report 2026-12-22 (Phantom Muspah, a twisted bow and Dizana's
		// quiver: "always showing me that blowpipe/knives/bowfa is better"):
		// the weapon strip swaps the weapon on a set whose arrows already sit
		// in the quiver, and the dragon arrows' +60 ranged strength was added
		// to weapons that fire their own darts, crystal or knives.
		Req request = req();
		Gear arrows = byName("dragon arrow");
		for (String weapon : new String[]{"toxic blowpipe", "bow of faerdhinen", "dragon knife"}) {
			Kit swapped = worn("twisted bow", null, "blessed dizana's quiver").withQuiverAmmo(arrows).with(Slot.WEAPON, byName(weapon));
			Result alone = new Calc().calculate(request, worn(weapon, null, "blessed dizana's quiver"));
			Result carried = new Calc().calculate(request, swapped);
			assertEquals(0, QuiverAmmo.strength(swapped), weapon + " cannot fire arrows");
			assertEquals(0, QuiverAmmo.accuracy(swapped), weapon + " cannot fire arrows");
			assertEquals(alone.getMaxHit(), carried.getMaxHit(), weapon);
			assertEquals(alone.getDps(), carried.getDps(), 1e-9, weapon);
		}
		Kit bow = worn("twisted bow", null, "blessed dizana's quiver").withQuiverAmmo(arrows);
		assertEquals(61, QuiverAmmo.strength(bow), "the bow still fires them: +60 and the quiver's own +1");
	}

	@Test
	@DisplayName("crossbow bolts relocate; a ballista's javelins and a plain cape do not")
	void scoping() {
		assertTrue(QuiverAmmo.relocatable(
			worn("dragon crossbow", "ruby dragon bolts (e)", "blessed dizana's quiver")));
		assertFalse(QuiverAmmo.relocatable(
			worn("heavy ballista", "dragon javelin", "blessed dizana's quiver")),
			"the quiver holds arrows and bolts, not javelins");
		assertFalse(QuiverAmmo.relocatable(
			worn("magic shortbow (i)", "amethyst arrow", "ava's assembler")),
			"no quiver, no relocation");
		assertFalse(QuiverAmmo.relocatable(
			worn("toxic blowpipe", null, "blessed dizana's quiver")),
			"a blowpipe's darts are its own business");
	}
}
