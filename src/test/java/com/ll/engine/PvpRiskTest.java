package com.ll.engine;

import com.ll.data.Gear;
import com.ll.data.Slot;
import com.ll.data.Stats;
import java.util.HashMap;
import java.util.Map;
import org.junit.Assert;
import org.junit.Test;

public class PvpRiskTest {
	/** risksUnprotected() with the given protect-only flags and no pins. */
	private static boolean risked(Kit kit, java.util.Set<Integer> flagged) {
		return PvpRisk.risksUnprotected(kit, null, 3, java.util.Collections.emptySet(), flagged);
	}

	private static Gear item(int id, Slot slot, boolean tradeable, int price) {
		return new Gear(id, "Item" + id, "", slot, "", 0, false, true,
			tradeable, true, price, Stats.ZERO, Stats.ZERO, Stats.ZERO, null);
	}

	private static final Stats SOME_DEFENCE =
		new Stats(0, 0, 0, 0, 0, 0, 0, 0, 2);

	private static Gear untradeable(int id, String name, Slot slot, Stats bonuses) {
		return new Gear(id, name, "", slot, "", 0, false, true,
			false, true, null, Stats.ZERO, Stats.ZERO, bonuses, null);
	}

	private static Kit worn(Gear... items) {
		Map<Slot, Gear> gear = new HashMap<>();
		for (Gear g : items) {
			gear.put(g.getSlot(), g);
		}
		return new Kit(gear);
	}

	@Test
	public void tradeablesBeyondTheKeptSlotsAreTheRisk() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			item(2, Slot.BODY, true, 80),
			item(3, Slot.LEGS, true, 60),
			item(4, Slot.HEAD, true, 40),
			item(5, Slot.FEET, true, 20));
		PvpRisk.Assessment three = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(60, three.riskGp);
		Assert.assertEquals(3, three.kept.size());
		Assert.assertEquals(2, three.lost.size());
		Assert.assertEquals(20, PvpRisk.assess(kit, null, 4).riskGp);
	}

	@Test
	public void avariceSkullsTheWearerSoDefaultProtectionVanishes() {
		// The amulet of avarice keeps the wearer permanently skulled:
		// keep-3 becomes keep-0, keep-4 (Protect Item) becomes keep-1.
		Gear avarice = new Gear(9, "Amulet of avarice", "", Slot.NECK, "", 0,
			false, true, true, true, 500_000, Stats.ZERO, Stats.ZERO, Stats.ZERO, null);
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			item(2, Slot.BODY, true, 80),
			avarice);

		PvpRisk.Assessment skulled = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(0, skulled.kept.size());
		Assert.assertEquals(100 + 80 + 500_000, skulled.riskGp);

		PvpRisk.Assessment protect = PvpRisk.assess(kit, null, 4);
		Assert.assertEquals(1, protect.kept.size());
		Assert.assertEquals("the amulet itself is the most valuable piece",
			9, protect.kept.get(0).getId());
	}

	@Test
	public void costFreeBreakersChargeTheirRebuildFriction() {
		// Salve amulet(ei): gp cost 0 (free tomb re-obtain, imbue points
		// refunded) but the death still costs the rebuild errand - the
		// curated 150k friction charges into the risk total and the risk
		// cap, so it can never ride into a low-risk set as "safe".
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			untradeable(2, "salve amulet(ei)", Slot.NECK, SOME_DEFENCE));
		PvpRisk.Assessment fates = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(1, fates.untradeableCharges.size());
		Assert.assertEquals(2, fates.untradeableCharges.get(0).item.getId());
		Assert.assertEquals(150_000, fates.untradeableCharges.get(0).costGp);
		Assert.assertEquals(150_000, fates.riskGp);
	}

	@Test
	public void rebuildFrictionAloneNeverVetoesASet() {
		// Until 2026-12-21 a friction item (salve line, imbued rings and
		// masks) that would be lost vetoed the set at any cap. The errand
		// is in riskGp; the cap decides. Only the player's flag vetoes.
		java.util.Set<Integer> none = java.util.Collections.emptySet();
		Kit salve = worn(
			item(1, Slot.WEAPON, true, 100),
			untradeable(2, "salve amulet(ei)", Slot.NECK, SOME_DEFENCE));
		Assert.assertFalse("an unflagged salve is the cap's business", risked(salve, none));
		Assert.assertEquals("and the cap sees its errand", 150_000, PvpRisk.riskGp(salve, null, 3));
		// Flagged, a salve can never ride: no kept slot protects it.
		Assert.assertTrue(risked(salve, java.util.Set.of(2)));

		// Warrior ring (i) with cheap tradeables: it ranks into the kept
		// slots - protected, flagged or not.
		Kit protectedRing = worn(
			item(1, Slot.WEAPON, true, 100),
			untradeable(3, "warrior ring (i)", Slot.RING, SOME_DEFENCE));
		Assert.assertFalse(risked(protectedRing, none));
		Assert.assertFalse(risked(protectedRing, java.util.Set.of(3)));

		// The same ring displaced from the kept slots by pricier gear is
		// lost: fine unflagged (110k of risk), a veto once flagged.
		Kit displacedRing = worn(
			item(1, Slot.WEAPON, true, 100_000_000),
			item(2, Slot.BODY, true, 50_000_000),
			item(4, Slot.LEGS, true, 20_000_000),
			untradeable(3, "warrior ring (i)", Slot.RING, SOME_DEFENCE));
		Assert.assertFalse(risked(displacedRing, none));
		Assert.assertEquals(110_000, PvpRisk.riskGp(displacedRing, null, 3));
		Assert.assertTrue(risked(displacedRing, java.util.Set.of(3)));
	}

	@Test
	public void imbuedConvertsCarryTheirReimbueFrictionInThePool() {
		// Warrior ring (i): the killer gets the 60k base ring and the
		// victim owes a re-imbue visit - loss price is 60k + 50k friction.
		Kit kit = worn(
			untradeable(3, "warrior ring (i)", Slot.RING, SOME_DEFENCE));
		PvpRisk.Assessment fates = PvpRisk.assess(kit, null, 0);
		Assert.assertEquals(110_000, fates.riskGp);
		Assert.assertEquals(110_000, fates.valueOf(
			kit.get(Slot.RING)));
	}

	@Test
	public void untradeablesAreKeptOutsideTheSlotRanking() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			item(2, Slot.BODY, false, 999_999),
			item(3, Slot.LEGS, false, 999_999));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(0, risk.riskGp);
		Assert.assertEquals(1, risk.kept.size());
	}

	@Test
	public void theCarriedSpecWeaponCompetesForKeptSlotsAndCanDisplaceCheaperGear() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			item(2, Slot.BODY, true, 80),
			item(3, Slot.LEGS, true, 60));
		// Without the spec weapon: everything kept.
		Assert.assertEquals(0, PvpRisk.assess(kit, null, 3).riskGp);
		// A pricey carried spec weapon takes a kept slot; the 60 is lost.
		Gear spec = item(9, Slot.WEAPON, true, 500);
		PvpRisk.Assessment risk = PvpRisk.assess(kit, spec, 3);
		Assert.assertEquals(60, risk.riskGp);
		Assert.assertEquals("Item9", risk.kept.get(0).getName());
	}

	@Test
	public void aTrouverClassUntradeableAddsTheFlat500kManglFeeToTheRisk() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			untradeable(2, "Infernal cape", Slot.CAPE, SOME_DEFENCE));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(500_000L, risk.riskGp);
		Assert.assertEquals(1, risk.untradeableCharges.size());
		Assert.assertEquals("Infernal cape", risk.untradeableCharges.get(0).item.getName());
		Assert.assertEquals(500_000L, risk.untradeableCharges.get(0).costGp);
	}

	@Test
	public void aBreakableUntradeableAddsItsOwnWikiRepairFee() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			untradeable(2, "Fire cape", Slot.CAPE, SOME_DEFENCE),
			untradeable(3, "Rune defender", Slot.SHIELD, SOME_DEFENCE));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(150_000L + 35_000L, risk.riskGp);
		// Biggest fee first, for the panel's itemised breakdown.
		Assert.assertEquals("Fire cape", risk.untradeableCharges.get(0).item.getName());
		Assert.assertEquals("Rune defender", risk.untradeableCharges.get(1).item.getName());
	}

	@Test
	public void untradeablesWithoutCombatStatsStillCostNothing() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			untradeable(2, "Graceful hood", Slot.HEAD, Stats.ZERO),
			untradeable(3, "Completely unknown cosmetic", Slot.CAPE, Stats.ZERO));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(0, risk.riskGp);
		Assert.assertTrue(risk.untradeableCharges.isEmpty());
	}

	@Test
	public void anUncuratedCombatUntradeableDefaultsToTheConservative500k() {
		// Unknowns must not smuggle into "low-risk" sets for free.
		Kit kit = worn(
			untradeable(2, "Some future combat relic", Slot.BODY, SOME_DEFENCE));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(UntradeableDeathCosts.UNKNOWN_COMBAT_UNTRADEABLE_GP, risk.riskGp);
	}

	@Test
	public void anUntradeableCarriedSpecWeaponAddsItsFeeToo() {
		Kit kit = worn(item(1, Slot.WEAPON, true, 100));
		Gear spec = untradeable(9, "Void knight mace", Slot.WEAPON, SOME_DEFENCE);
		PvpRisk.Assessment risk = PvpRisk.assess(kit, spec, 3);
		Assert.assertEquals(20_000L, risk.riskGp);
		Assert.assertEquals("Void knight mace", risk.untradeableCharges.get(0).item.getName());
	}

	@Test
	public void aConvertClassUntradeableCompetesForProtectionAndIsFreeWhenItWins() {
		// Slayer helmet (converts to a 1.5M black mask) worn with two cheap
		// tradeables: the helm ranks FIRST into the kept slots - protected,
		// no drop, no fee. This is why wildy slayers count it as one of
		// their 3 protected items.
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100_000),
			item(2, Slot.BODY, true, 50_000),
			untradeable(3, "Slayer helmet (i)", Slot.HEAD, SOME_DEFENCE));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(0, risk.riskGp);
		Assert.assertEquals("Slayer helmet (i)", risk.kept.get(0).getName());
		// 1.5M black mask component + 50k re-imbue rebuild friction.
		Assert.assertEquals(1_550_000L, risk.valueOf(risk.kept.get(0)));
		Assert.assertTrue(risk.untradeableCharges.isEmpty());
	}

	@Test
	public void aConvertClassUntradeableOutrankedByPricierItemsDropsAtItsComponentValue() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100_000_000),
			item(2, Slot.BODY, true, 50_000_000),
			item(4, Slot.LEGS, true, 20_000_000),
			untradeable(3, "Slayer helmet (i)", Slot.HEAD, SOME_DEFENCE));
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		// 1.5M black mask component + 50k re-imbue rebuild friction.
		Assert.assertEquals(1_550_000L, risk.riskGp);
		Assert.assertEquals("Slayer helmet (i)", risk.lost.get(0).getName());
	}

	@Test
	public void untradeableFeesStackOnTopOfTheTradeableLosses() {
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100),
			item(2, Slot.BODY, true, 80),
			item(3, Slot.LEGS, true, 60),
			item(4, Slot.HEAD, true, 40),
			untradeable(5, "Fire cape", Slot.CAPE, SOME_DEFENCE));
		// Kept 3 -> the 40 is lost, plus the fire cape repair fee.
		PvpRisk.Assessment risk = PvpRisk.assess(kit, null, 3);
		Assert.assertEquals(40L + 150_000L, risk.riskGp);
		Assert.assertEquals(3, risk.kept.size());
		Assert.assertEquals(1, risk.lost.size());
	}

	@Test
	public void theLeanRiskGpMatchesTheFullAssessmentExactly() {
		// The beam calls riskGp() thousands of times per optimize; it must
		// be the same number assess() reports, for every item class at once.
		Kit kit = worn(
			item(1, Slot.WEAPON, true, 100_000),
			item(2, Slot.BODY, true, 80_000),
			item(3, Slot.LEGS, true, 60_000),
			item(4, Slot.RING, true, 40),
			untradeable(5, "Fire cape", Slot.CAPE, SOME_DEFENCE),
			untradeable(6, "Slayer helmet (i)", Slot.HEAD, SOME_DEFENCE),
			untradeable(7, "Rune defender", Slot.SHIELD, SOME_DEFENCE),
			untradeable(8, "Amulet of the damned", Slot.NECK, SOME_DEFENCE));
		Gear spec = item(9, Slot.WEAPON, true, 500_000);
		for (Gear carried : new Gear[]{null, spec}) {
			for (int kept : new int[]{0, 1, 3, 4, 10}) {
				Assert.assertEquals(
					PvpRisk.assess(kit, carried, kept).riskGp,
					PvpRisk.riskGp(kit, carried, kept));
			}
		}
		// Empty set and the destroyed-on-death class too.
		Kit empty = worn(item(1, Slot.WEAPON, true, 0));
		Assert.assertEquals(PvpRisk.assess(empty, null, 3).riskGp,
			PvpRisk.riskGp(empty, null, 3));
	}

	/** The assess()-derived meaning of risksUnprotected - the lean
	 * production implementation must agree with this everywhere, ties
	 * included: a flagged, unpinned item that pays a fee or is lost. */
	private static boolean unprotectedViaAssess(Kit kit, Gear spec, int kept,
		java.util.Set<Integer> pinnedIds, java.util.Set<Integer> flagged) {
		PvpRisk.Assessment fates = PvpRisk.assess(kit, spec, kept);
		for (PvpRisk.Charge charge : fates.untradeableCharges) {
			if (flagged.contains(charge.item.getId()) && !pinnedIds.contains(charge.item.getId())) {
				return true;
			}
		}
		for (Gear lost : fates.lost) {
			if (flagged.contains(lost.getId()) && !pinnedIds.contains(lost.getId())) {
				return true;
			}
		}
		return false;
	}

	@Test
	public void theLeanRisksUnprotectedMatchesTheAssessmentSemanticsExactly() {
		// The beam calls risksUnprotected() per candidate set; it must agree
		// with the full assessment's kept/lost/charge classification
		// everywhere - a flagged charge-class item (salve), flagged
		// convertibles inside and outside the kept slots, pins, the avarice
		// skull, and value TIES at the kept boundary (stable order decides
		// which of two equals wins the slot).
		Gear tieA = item(21, Slot.BODY, true, 110_000);
		Gear tieRing = untradeable(3, "warrior ring (i)", Slot.RING, SOME_DEFENCE);
		// warrior ring (i) pools at 60k component + 50k friction = 110k -
		// an exact tie with tieA; body precedes ring in slot order.
		Kit[] loadouts = {
			worn(item(1, Slot.WEAPON, true, 100),
				untradeable(2, "salve amulet(ei)", Slot.NECK, SOME_DEFENCE)),
			worn(item(1, Slot.WEAPON, true, 100), tieRing),
			worn(item(1, Slot.WEAPON, true, 100_000_000),
				item(2, Slot.BODY, true, 50_000_000),
				item(4, Slot.LEGS, true, 20_000_000), tieRing),
			worn(item(1, Slot.WEAPON, true, 200_000), tieA, tieRing),
			worn(item(1, Slot.WEAPON, true, 100),
				new Gear(9, "Amulet of avarice", "", Slot.NECK, "", 0, false,
					true, true, true, 500_000, Stats.ZERO, Stats.ZERO,
					Stats.ZERO, null),
				untradeable(6, "Slayer helmet (i)", Slot.HEAD, SOME_DEFENCE)),
			worn(item(1, Slot.WEAPON, true, 100),
				untradeable(5, "Fire cape", Slot.CAPE, SOME_DEFENCE),
				untradeable(6, "Slayer helmet (i)", Slot.HEAD, SOME_DEFENCE),
				untradeable(8, "Amulet of the damned", Slot.NECK, SOME_DEFENCE)),
			worn(item(1, Slot.WEAPON, true, 100)),
		};
		Gear specTradeable = item(9, Slot.WEAPON, true, 500_000);
		Gear specFriction = untradeable(10, "salve amulet(i)", Slot.WEAPON, SOME_DEFENCE);
		java.util.List<java.util.Set<Integer>> pinSets = java.util.List.of(
			java.util.Collections.emptySet(),
			java.util.Set.of(2, 3),
			java.util.Set.of(6, 10));
		// The flags name tradeables, convertibles and the fee-class salves.
		java.util.List<java.util.Set<Integer>> flagSets = java.util.List.of(
			java.util.Collections.emptySet(),
			java.util.Set.of(2, 3, 6, 10),
			java.util.Set.of(1, 21),
			java.util.Set.of(3, 9));
		for (Kit kit : loadouts) {
			for (Gear spec : new Gear[]{null, specTradeable, specFriction}) {
				// kept=2 lands ON the tieA/tieRing boundary: exactly one of
				// the two 110k equals wins the slot, by stable pool order.
				for (int kept : new int[]{0, 1, 2, 3, 4}) {
					for (java.util.Set<Integer> pins : pinSets) {
						for (java.util.Set<Integer> flags : flagSets) {
							Assert.assertEquals(
								"kept=" + kept + " pins=" + pins + " flags=" + flags,
								unprotectedViaAssess(kit, spec, kept, pins, flags),
								PvpRisk.risksUnprotected(kit, spec, kept, pins, flags));
						}
					}
				}
			}
		}
	}

	@Test
	public void protectOnlyItemsAreVetoedWhenTheyLandInTheLostPile() {
		// User flag "only bring if protected on death": a plain tradeable
		// with no friction is normally fine to risk, but once flagged the
		// set is vetoed exactly when the item ranks OUTSIDE the kept slots.
		java.util.Set<Integer> flag = java.util.Set.of(2);
		java.util.Set<Integer> noPins = java.util.Collections.emptySet();

		// Kept: the flagged body ranks into the top-3, so it is protected.
		Kit kept = worn(
			item(1, Slot.WEAPON, true, 100),
			item(2, Slot.BODY, true, 80),
			item(3, Slot.LEGS, true, 60));
		Assert.assertFalse("protected flagged item is fine",
			PvpRisk.risksUnprotected(kept, null, 3, noPins, flag));

		// Displaced: pricier gear pushes the flagged body into the lost pile.
		Kit lost = worn(
			item(1, Slot.WEAPON, true, 100_000_000),
			item(4, Slot.LEGS, true, 50_000_000),
			item(5, Slot.HEAD, true, 20_000_000),
			item(2, Slot.BODY, true, 80));
		Assert.assertTrue("flagged item in the lost pile vetoes the set",
			PvpRisk.risksUnprotected(lost, null, 3, noPins, flag));

		// A pinned flagged item is the player's explicit pick - never vetoes.
		Assert.assertFalse("pinned overrides the protect-only flag",
			PvpRisk.risksUnprotected(lost, null, 3, java.util.Set.of(2), flag));

		// Unflagged: the same displaced set is perfectly legal.
		Assert.assertFalse("unflagged tradeables may be risked",
			PvpRisk.risksUnprotected(lost, null, 3, noPins, noPins));
	}

	@Test
	public void nothingFlaggedNothingVetoed() {
		// With no flags the pass exits early whatever the set holds: a
		// salve's errand, a displaced imbued ring, plain tradeables.
		java.util.Set<Integer> noPins = java.util.Collections.emptySet();
		Kit salveSet = worn(
			item(1, Slot.WEAPON, true, 100_000_000),
			item(4, Slot.LEGS, true, 50_000_000),
			item(5, Slot.HEAD, true, 20_000_000),
			untradeable(3, "warrior ring (i)", Slot.RING, SOME_DEFENCE),
			untradeable(2, "salve amulet(ei)", Slot.NECK, SOME_DEFENCE));
		for (int kept : new int[]{0, 1, 3, 4}) {
			Assert.assertFalse("kept=" + kept,
				PvpRisk.risksUnprotected(salveSet, null, kept, noPins, noPins));
		}
	}

}
