package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Prayer bonus breaks a DPS tie only while something with real drain is
 * up (GitHub pull request 21: a prayerless pick put the Proselyte
 * hauberk over the sturdier rune platebody; Andrew 2026-12-07: "offensive
 * and defensive prayers should be considered differently... the lowest
 * level offensive prayers barely do any drain"). A protection prayer in
 * reach counts, and so does an offensive prayer above the first tier
 * (wiki Prayer: drain effect 1 for the first tier, 6 for the second, 12
 * for a protection prayer).
 */
class PrayerTieBreakTest {
	private static Tables data;
	private static Mob giant;
	private static final Map<Integer, Integer> BANK = new HashMap<>();

	@BeforeAll
	static void load() {
		data = new DataService().load();
		// Melee only: Protect from Melee (43) is the one prayer that helps.
		giant = data.searchMonsters("hill giant", 1).get(0);
		for (String name : new String[]{"Rune scimitar", "Rune full helm", "Proselyte sallet"}) {
			Gear item = data.getGearItems().stream()
				.filter(g -> g.getName().equalsIgnoreCase(name) && g.isStandardGear())
				.findFirst().orElseThrow(() -> new AssertionError(name));
			BANK.put(item.getId(), 1);
		}
	}

	private static Levels prayer(int level) {
		return new Levels(99, 99, 99, 99, 99, level, 99);
	}

	private static Req request(int level, PrayerBonuses prayers) {
		return TestRequests.of(giant, Style.MELEE, prayer(level), prayers, null, 0, CandidateMode.OWNED_ONLY,
			true, false, new Owned(BANK, true), 1);
	}

	private static String helm(Req request) {
		Optimizer optimizer = new Optimizer();
		Result top = optimizer.fillDpsNeutralSlots(data, request, optimizer.optimize(data, request).get(0));
		return top.getKit().get(Slot.HEAD).getName();
	}

	@Test
	@DisplayName("no prayer bonus for a prayerless pick until Protect from Melee is in reach at 43")
	void aProtectionPrayerCounts() {
		assertFalse(request(1, PrayerBonuses.NONE).praying());
		assertFalse(request(42, PrayerBonuses.NONE).praying(), "one level short of Protect from Melee");
		assertTrue(request(43, PrayerBonuses.NONE).praying());
	}

	@Test
	@DisplayName("a first-tier offensive prayer earns no prayer bonus, the second tier does")
	void theFirstTierBarelyDrains() {
		assertFalse(request(9, PrayerBonuses.bestAvailable(prayer(9))).praying(),
			"Burst of Strength + Clarity of Thought");
		assertTrue(request(16, PrayerBonuses.bestAvailable(prayer(16))).praying(),
			"Superhuman Strength + Improved Reflexes");
	}

	@Test
	@DisplayName("a request copied with another prayer pick answers for the new pick")
	void aCopyAnswersForItself() {
		Req none = request(1, PrayerBonuses.NONE);
		assertFalse(none.praying());
		assertTrue(none.withPrayers(PrayerBonuses.bestAvailable(Levels.MAXED)).praying());
		assertFalse(none.praying(), "the original keeps its own answer");
	}

	@Test
	@DisplayName("an account that prays nothing wears the sturdier rune full helm over the Proselyte sallet")
	void prayerlessTiesGoToDefence() {
		assertEquals("Rune full helm", helm(request(1, PrayerBonuses.NONE)));
		assertEquals("Rune full helm", helm(request(9, PrayerBonuses.bestAvailable(prayer(9)))));
	}

	@Test
	@DisplayName("with Protect from Melee in reach the Proselyte sallet keeps the tie, offensive prayer or not")
	void prayingTiesGoToPrayerBonus() {
		assertEquals("Proselyte sallet", helm(request(43, PrayerBonuses.NONE)));
		assertEquals("Proselyte sallet", helm(request(99, PrayerBonuses.bestAvailable(Levels.MAXED))));
	}
}
