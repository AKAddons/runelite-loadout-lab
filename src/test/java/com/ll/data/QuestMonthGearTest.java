package com.ll.data;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The wearable items of Quest Month, November 2026 (Andrew 2026-11-25: "any
 * new items including teleports could be helpful to add"), in through the wiki
 * intake until the cdn carries them. Ids are gameval ItemID constants
 * (runelite-api 1.13.8).
 */
class QuestMonthGearTest {
	private static final int PINK_SNELM = 34801;          // ItemID.SNAILQUEST_SNELM
	private static final int HEAVY_BONESACK = 34840;      // ItemID.HEAVY_BONESACK
	private static final int HEAVY_BONESACK_OPEN = 34842; // ItemID.HEAVY_BONESACK_OPEN
	private static final int BONESACK = 7918;
	private static final int PAINTED_SHORTSWORD = 34766;  // ItemID.PAINTED_SHORTSWORD
	private static final int PAINTED_KITESHIELD = 34769;  // ItemID.PAINTED_KITESHIELD
	private static final int PAINTED_SHORTBOW = 34772;    // ItemID.PAINTED_SHORTBOW
	private static final int BRONZE_SWORD = 1277;
	private static final int BRONZE_KITESHIELD = 1189;
	private static final int SHORTBOW = 841;
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	@Test
	@DisplayName("the pink snelm (A Shell of a Friend) is a tradeable members' helm with the other snelms' defences")
	void pinkSnelm() {
		Gear snelm = data.getGear(PINK_SNELM);
		assertNotNull(snelm, "ItemID.SNAILQUEST_SNELM 34801 is in the corpus");
		assertEquals(Slot.HEAD, snelm.slot);
		assertEquals(8, snelm.defensive.slash);
		assertEquals(-3, snelm.offensive.magic);
		assertTrue(snelm.standardGear, "standard gear");
		assertTrue(snelm.tradeable, "tradeable");
	}

	@Test
	@DisplayName("the heavy bonesack (Rag and Bone Man III) is an untradeable cape with the bonesack's defences, and the open one counts as the same item")
	void heavyBonesack() {
		Gear sack = data.getGear(HEAVY_BONESACK);
		assertNotNull(sack, "ItemID.HEAVY_BONESACK 34840 is in the corpus");
		assertEquals(Slot.CAPE, sack.slot);
		assertEquals(data.getGear(BONESACK).defensive.stab, sack.defensive.stab);
		assertEquals(4, sack.defensive.magic);
		assertFalse(sack.tradeable, "untradeable");
		assertTrue(data.isVariant(HEAVY_BONESACK_OPEN), "the open sack is a variant of the closed one");
		assertFalse(data.isVariant(HEAVY_BONESACK));
	}

	@Test
	@DisplayName("Diango's painted shortsword, kiteshield and shortbow are free-to-play twins of the bronze shortsword, bronze kiteshield and shortbow")
	void paintedGear() {
		Gear sword = data.getGear(PAINTED_SHORTSWORD);
		Gear shield = data.getGear(PAINTED_KITESHIELD);
		Gear bow = data.getGear(PAINTED_SHORTBOW);
		assertNotNull(sword, "ItemID.PAINTED_SHORTSWORD 34766");
		assertNotNull(shield, "ItemID.PAINTED_KITESHIELD 34769");
		assertNotNull(bow, "ItemID.PAINTED_SHORTBOW 34772");
		assertEquals(Slot.WEAPON, sword.slot);
		assertEquals(data.getGear(BRONZE_SWORD).offensive.stab, sword.offensive.stab);
		assertEquals(data.getGear(BRONZE_SWORD).category, sword.category);
		assertFalse(sword.twoh);
		assertEquals(Slot.SHIELD, shield.slot);
		assertEquals(data.getGear(BRONZE_KITESHIELD).defensive.slash, shield.defensive.slash);
		assertEquals(Slot.WEAPON, bow.slot);
		assertEquals(data.getGear(SHORTBOW).offensive.ranged, bow.offensive.ranged);
		assertEquals(data.getGear(SHORTBOW).category, bow.category);
		assertTrue(bow.twoh, "a bow takes both hands");
		for (Gear item : new Gear[]{sword, shield, bow}) {
			assertFalse(item.members, item.name + " is free-to-play");
			assertTrue(item.tradeable, item.name + " is tradeable");
		}
	}
}
