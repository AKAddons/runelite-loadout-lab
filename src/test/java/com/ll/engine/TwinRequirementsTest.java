package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Tables;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Skill;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A broken, locked, inactive or uncharged row asks for the levels its
 * same-name twin does (field report 2026-11-30: a low Defence account was
 * shown broken void - the Broken rows had no requirement rows at all, so
 * they passed the level gate their repaired twins failed).
 */
class TwinRequirementsTest {
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static Gear row(String norm, String version) {
		for (Gear item : data.getGearItems()) {
			if (item.getNorm().equals(norm) && item.getVer().equals(version)) {
				return item;
			}
		}
		throw new AssertionError("corpus is missing: " + norm + " (" + version + ")");
	}

	/** 99 in everything but Defence. */
	private static Profile oneDefence() {
		Map<Skill, Integer> levels = new EnumMap<>(Skill.class);
		for (Skill skill : Skill.values()) {
			levels.put(skill, 99);
		}
		levels.put(Skill.DEFENCE, 1);
		return new Profile(levels, Profile.MAXED.getCq());
	}

	@Test
	@DisplayName("broken void asks for 42 Defence, a broken dragon defender for 60, a broken fighter torso for 40")
	void brokenRowsCarryTheirTwinsLevels() {
		assertEquals(42, row("void knight top", "broken").getRequirements().getSkills().get("defence"));
		assertEquals(42, row("elite void robe", "broken").getRequirements().getSkills().get("defence"));
		assertEquals(42, row("void ranger helm", "broken").getRequirements().getSkills().get("defence"));
		assertEquals(60, row("dragon defender", "broken").getRequirements().getSkills().get("defence"));
		assertEquals(40, row("fighter torso", "broken").getRequirements().getSkills().get("defence"));
		assertEquals(75, row("serpentine helm", "uncharged").getRequirements().getSkills().get("defence"));
	}

	@Test
	@DisplayName("a row's own levels are kept: only a row with none takes its twin's")
	void ownLevelsStay() {
		assertEquals(70, row("crystal axe", "inactive").getRequirements().getSkills().get("woodcutting"));
		assertEquals(71, row("crystal axe", "active").getRequirements().getSkills().get("woodcutting"));
	}

	@Test
	@DisplayName("a 1 Defence account can wear no void piece, broken or repaired")
	void oneDefenceWearsNoVoid() {
		Profile pure = oneDefence();
		int seen = 0;
		for (Gear item : data.getGearItems()) {
			// "void " with the space: the Voidwaker is no void piece.
			if (!item.getNorm().contains("void ")) {
				continue;
			}
			seen++;
			assertFalse(pure.canWear(item), item.getNorm() + " (" + item.getVer() + ")");
		}
		assertTrue(seen >= 14, "void rows seen: " + seen);
	}

	@Test
	@DisplayName("no gear row wears for free beside a same-name row that asks for levels")
	void noFreeTwinInTheCorpus() {
		Map<String, Boolean> asks = new HashMap<>();
		for (Gear item : data.getGearItems()) {
			asks.merge(item.getNorm(), !item.getRequirements().getSkills().isEmpty(), Boolean::logicalOr);
		}
		List<String> free = new ArrayList<>();
		for (Gear item : data.getGearItems()) {
			if (asks.get(item.getNorm()) && item.getRequirements().getSkills().isEmpty()) {
				free.add(item.getId() + " " + item.getNorm() + " (" + item.getVer() + ")");
			}
		}
		assertTrue(free.isEmpty(), "run python scripts/wiki_intake.py --twins-only: " + free);
	}

	@Test
	@DisplayName("the game-best ranged set of a 1 Defence account at Graardor holds nothing a twin of which it cannot wear")
	void gameBestRespectsTheTwin() {
		Profile pure = oneDefence();
		Mob graardor = data.searchMonsters("general graardor", 1).get(0);
		Levels levels = new Levels(99, 99, 1, 99, 99, 99, 99);
		for (Style style : new Style[]{Style.MELEE, Style.RANGED, Style.MAGIC}) {
			Req request = new Req(graardor, style, levels, PrayerBonuses.bestAvailable(levels),
				null, 0, CandidateMode.ALL_STANDARD, true, false, Owned.EMPTY, pure, 3);
			List<Result> results = new Optimizer().optimize(data, request);
			assertFalse(results.isEmpty(), style + ": no result");
			for (Result result : results) {
				for (Gear worn : result.getKit().items()) {
					for (Gear twin : data.getGearItems()) {
						if (twin.getNorm().equals(worn.getNorm())) {
							assertTrue(pure.canWear(twin), style + " wears " + worn.getNorm() + " (" + worn.getVer()
								+ ") but cannot wear its twin (" + twin.getVer() + ")");
						}
					}
				}
			}
		}
	}
}
