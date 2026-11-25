package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Slot;
import com.ll.data.Tables;
import com.ll.data.MonsterGroups;
import com.ll.data.Mob;
import java.util.EnumMap;
import java.util.List;
import org.junit.Assert;
import org.junit.Test;

/**
 * Royal Titans phase model (field report 2026-08-10: "even the noxious
 * halberd can't reach them in phase 1"; wiki-verified): the group
 * carries synthetic "(Out of reach)" forms per titan - melee-immune,
 * with the wiki's hidden +500% (6x) ranged accuracy that lasts while
 * they are out of melee distance. The near-phase base rows keep all
 * three styles; the roster kit must therefore seat a ranged answer.
 */
public class RoyalTitansTest {
	private static Tables data;

	private static Tables data() {
		if (data == null) {
			data = new DataService().load();
		}
		return data;
	}

	private static Mob farTitan(String name) {
		for (MonsterGroups.MonsterGroup group : MonsterGroups.load(data())) {
			if (!"Royal Titans".equals(group.getName())) {
				continue;
			}
			for (Mob mob : group.getMobs()) {
				if (mob.getName().toLowerCase().contains(name)
					&& mob.label().contains("Out of reach")) {
					return mob;
				}
			}
		}
		throw new AssertionError("no out-of-reach form for " + name);
	}

	@Test
	public void farFormsAreMeleeImmuneNearFormsAreNot() {
		Mob far = farTitan("branda");
		Assert.assertTrue(com.ll.engine.Immunity.styleImmune(far, Style.MELEE));
		Assert.assertFalse(com.ll.engine.Immunity.styleImmune(far, Style.RANGED));
		Mob near = data().searchMonsters("branda the fire queen", 1).get(0);
		Assert.assertFalse("the near-phase base row keeps melee",
			com.ll.engine.Immunity.styleImmune(near, Style.MELEE));
		Assert.assertTrue(com.ll.engine.Immunity.styleImmune(farTitan("eldric"), Style.MELEE));
	}

	@Test
	public void outOfReachGrantsSixTimesRangedAccuracyOnly() {
		Mob near = data().searchMonsters("branda the fire queen", 1).get(0);
		Mob far = farTitan("branda");
		EnumMap<Slot, Gear> gear = new EnumMap<>(Slot.class);
		for (Gear g : data().getGearItems()) {
			if (g.getNorm().equals("twisted bow") && g.isStandardGear()) {
				gear.put(Slot.WEAPON, g);
			}
			if (g.getNorm().equals("dragon arrow") && g.isStandardGear()) {
				gear.put(Slot.AMMO, g);
			}
		}
		Kit kit = new Kit(gear);
		Result atNear = calc(near, kit);
		Result atFar = calc(far, kit);
		Assert.assertEquals("the multiplier is accuracy-only",
			atNear.getMaxHit(), atFar.getMaxHit());
		Assert.assertEquals("attack roll is exactly 6x while out of reach",
			atNear.getAr() * 6, atFar.getAr());
		Assert.assertTrue("6x must bite against +700 ranged defence",
			atFar.getAccuracy() > atNear.getAccuracy() * 2);
	}

	private static Result calc(Mob mob, Kit kit) {
		Req request = TestRequests.of(mob, Style.RANGED,
			Levels.MAXED, PrayerBonuses.bestAvailable(Levels.MAXED), null, 0,
			CandidateMode.ALL_STANDARD, true, false, Owned.EMPTY, 1);
		Result result = new Calc().calculate(request, kit);
		Assert.assertNotNull(result);
		return result;
	}

	@Test
	public void theGroupCarriesSixForms() {
		for (MonsterGroups.MonsterGroup group : MonsterGroups.load(data())) {
			if ("Royal Titans".equals(group.getName())) {
				Assert.assertEquals(6, group.getMobs().size());
				List<Mob> mobs = group.getMobs();
				long far = mobs.stream().filter(m -> m.label().contains("Out of reach")).count();
				Assert.assertEquals(2, far);
				return;
			}
		}
		throw new AssertionError("Royal Titans group missing");
	}
}
