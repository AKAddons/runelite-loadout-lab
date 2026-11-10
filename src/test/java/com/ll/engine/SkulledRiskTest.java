package com.ll.engine;

import com.ll.data.Gear;
import com.ll.data.Slot;
import com.ll.data.Stats;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-11-05: "it already gives you the choice to limit
 * your risk, except it doesnt take into account being skulled". The
 * skull was only ever inferred from a worn amulet of avarice; a player
 * skulled any other way still kept 3. Wiki (Items Kept on Death, read
 * 2026-11-09): skulled "the number of protected items is zero", and
 * Protect Item "always protects an additional item, no matter the skull
 * status of a player".
 */
class SkulledRiskTest {

	private static Gear item(int id, Slot slot, int price) {
		return new Gear(id, "Item" + id, "", slot, "", 0, false, true,
			true, true, price, Stats.ZERO, Stats.ZERO, Stats.ZERO, null);
	}

	private static Gear avarice() {
		return new Gear(9, "Amulet of avarice", "", Slot.NECK, "", 0,
			false, true, true, true, 500_000, Stats.ZERO, Stats.ZERO, Stats.ZERO, null);
	}

	private static Kit worn(Gear... items) {
		Map<Slot, Gear> gear = new HashMap<>();
		for (Gear g : items) gear.put(g.getSlot(), g);
		return new Kit(gear);
	}

	@Test
	@DisplayName("a skulled player keeps nothing, one item with Protect Item")
	void skulledKeepsNoneOrOne() {
		assertEquals(0, PvpRisk.ks(1, false, true));
		assertEquals(1, PvpRisk.ks(1, true, true));
	}

	@Test
	@DisplayName("unskulled still keeps 3, 4 with Protect Item")
	void unskulledIsUnchanged() {
		assertEquals(3, PvpRisk.ks(1, false, false));
		assertEquals(4, PvpRisk.ks(1, true, false));
	}

	@Test
	@DisplayName("a High Risk world keeps nothing and off stays unconstrained, skull or not")
	void theSkullNeverLoosensTheOtherModes() {
		assertEquals(0, PvpRisk.ks(2, true, true));
		assertEquals(0, PvpRisk.ks(2, false, false));
		assertEquals(-1, PvpRisk.ks(0, true, true), "off is unconstrained");
	}

	@Test
	@DisplayName("skulled with no Protect Item, every tradeable worn is the risk")
	void skulledLosesEveryTradeable() {
		Kit kit = worn(item(1, Slot.WEAPON, 100), item(2, Slot.BODY, 80), item(3, Slot.LEGS, 60));
		int ks = PvpRisk.ks(1, false, true);
		PvpRisk.Assessment death = PvpRisk.assess(kit, null, ks);
		assertEquals(240, death.riskGp);
		assertTrue(death.kept.isEmpty());
		assertEquals(240, PvpRisk.riskGp(kit, null, ks), "the beam's lean price agrees with the card's");
	}

	@Test
	@DisplayName("skulled with Protect Item keeps only the most valuable item")
	void skulledProtectItemKeepsTheBest() {
		Kit kit = worn(item(1, Slot.WEAPON, 100), item(2, Slot.BODY, 80), item(3, Slot.LEGS, 60));
		int ks = PvpRisk.ks(1, true, true);
		PvpRisk.Assessment death = PvpRisk.assess(kit, null, ks);
		assertEquals(140, death.riskGp);
		assertEquals(1, death.kept.size());
		assertEquals(1, death.kept.get(0).id);
		assertEquals(140, PvpRisk.riskGp(kit, null, ks));
	}

	@Test
	@DisplayName("the amulet of avarice and the Skulled chip together still keep one item under Protect Item")
	void avariceDoesNotTakeTheSkullTwice() {
		// The avarice mapping read "fewer than 4 kept" as "no Protect
		// Item"; a chip-skulled count of 1 must not fall to 0.
		Kit kit = worn(item(1, Slot.WEAPON, 100), item(2, Slot.BODY, 80), avarice());
		assertEquals(1, PvpRisk.assess(kit, null, PvpRisk.ks(1, true, true)).kept.size());
		assertEquals(0, PvpRisk.assess(kit, null, PvpRisk.ks(1, false, true)).kept.size());
		assertEquals(180, PvpRisk.riskGp(kit, null, PvpRisk.ks(1, true, true)));
	}

	@Test
	@DisplayName("the amulet of avarice alone still skulls its wearer")
	void avariceAloneStillSkulls() {
		Kit kit = worn(item(1, Slot.WEAPON, 100), item(2, Slot.BODY, 80), avarice());
		assertEquals(0, PvpRisk.assess(kit, null, PvpRisk.ks(1, false, false)).kept.size());
		assertEquals(1, PvpRisk.assess(kit, null, PvpRisk.ks(1, true, false)).kept.size());
	}
}
