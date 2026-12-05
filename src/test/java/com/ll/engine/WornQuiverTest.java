package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Tables;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Worn card (pull request 20) reads the equipment slots; Dizana's
 * quiver keeps its ammunition outside them (field report 2026-12-03). A
 * bow worn the way the Yours card shows it - arrows in the quiver, a
 * blessing in the ammo slot - must be scored with its arrows.
 */
@DisplayName("the Worn set with a Dizana's quiver")
class WornQuiverTest {
	static Tables data;
	static Req ranged;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		Mob giant = data.searchMonsters("fire giant", 1).get(0);
		ranged = TestRequests.of(giant, Style.RANGED, Levels.MAXED,
			PrayerBonuses.bestAvailable(Levels.MAXED), null, 0, CandidateMode.OWNED_ONLY, true, false,
			Owned.EMPTY, 1);
	}

	static int id(String name) {
		for (Gear gear : data.getGearItems()) {
			if (gear.getNorm().equals(name) && gear.isStandardGear()) {
				return gear.getId();
			}
		}
		throw new AssertionError("no " + name);
	}

	static Result wear(Kit kit) {
		return new Optimizer().wear(data, ranged, kit);
	}

	@Test
	@DisplayName("arrows in the quiver with a blessing in the ammo slot score as the arrows in the slot do")
	void quiverArrowsFire() {
		int bow = id("twisted bow"), quiver = id("dizana's quiver"), arrows = id("dragon arrow"), blessing = id("rada's blessing 4");
		Kit inQuiver = Optimizer.worn(data, List.of(bow, quiver, blessing), List.of(arrows));
		Kit inSlot = Optimizer.worn(data, List.of(bow, quiver, arrows), List.of());
		Kit none = Optimizer.worn(data, List.of(bow, quiver, blessing), List.of());
		assertEquals("Dragon arrow", inQuiver.quiverAmmo.getName());
		assertNull(none.quiverAmmo);
		assertEquals(wear(inSlot).getMaxHit(), wear(inQuiver).getMaxHit());
		assertEquals(wear(inSlot).getDps(), wear(inQuiver).getDps(), 1e-9);
		assertTrue(wear(inQuiver).getMaxHit() > wear(none).getMaxHit(), "the arrows are what the bow fires");
		assertTrue(wear(inQuiver).getDps() > wear(none).getDps());
	}

	@Test
	@DisplayName("a quiver left in the bank loads nothing, and bolts in a worn quiver do not load a bow")
	void onlyAWornQuiverWithFittingAmmo() {
		int bow = id("twisted bow"), quiver = id("dizana's quiver"), blessing = id("rada's blessing 4");
		assertNull(Optimizer.worn(data, List.of(bow, blessing), List.of(id("dragon arrow"))).quiverAmmo, "no quiver worn");
		assertNull(Optimizer.worn(data, List.of(bow, quiver, blessing), List.of(id("runite bolts"))).quiverAmmo, "bolts and a bow");
	}

	@Test
	@DisplayName("nothing worn, or only ids the gear data does not know, is no Worn set")
	void nothingWorn() {
		assertNull(Optimizer.worn(data, List.of(), List.of()));
		assertNull(Optimizer.worn(data, List.of(-5), List.of()));
	}
}
