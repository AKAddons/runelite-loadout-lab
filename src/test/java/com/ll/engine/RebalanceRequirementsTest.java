package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Tables;
import java.util.EnumMap;
import java.util.Map;
import net.runelite.api.Skill;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The weapons whose levels the game raised on 11 May 2022 (Equipment
 * Rebalance: Tier Changes) ask for the raised levels. The curated
 * requirements table still held the old ones until 2026-12-22: found while
 * checking a twisted bow report, the bow stood at 75 Ranged. Each level here
 * was read from the item's wiki page that day.
 */
class RebalanceRequirementsTest {
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	/** Every row whose name holds the words asks for the level; returns how many rows that was. */
	private static int rows(String words, String skill, int level) {
		int seen = 0;
		for (Gear item : data.getGearItems()) {
			if (!item.getNorm().contains(words)) {
				continue;
			}
			seen++;
			assertEquals(level, item.getRequirements().getSkills().get(skill),
				item.getNorm() + " (" + item.getVer() + ") " + skill);
		}
		assertTrue(seen > 0, "corpus is missing: " + words);
		return seen;
	}

	private static Profile all99But(Skill skill, int level) {
		Map<Skill, Integer> levels = new EnumMap<>(Skill.class);
		for (Skill each : Skill.values()) {
			levels.put(each, 99);
		}
		levels.put(skill, level);
		return new Profile(levels, Profile.MAXED.getCq());
	}

	private static Gear named(String norm) {
		for (Gear item : data.getGearItems()) {
			if (item.getNorm().equals(norm)) {
				return item;
			}
		}
		throw new AssertionError("corpus is missing: " + norm);
	}

	@Test
	@DisplayName("the twisted bow asks for 85 Ranged")
	void twistedBow() {
		assertEquals(1, rows("twisted bow", "ranged", 85));
	}

	@Test
	@DisplayName("an 84 Ranged account cannot wield the twisted bow, an 85 Ranged account can")
	void twistedBowGate() {
		Gear bow = named("twisted bow");
		assertFalse(all99But(Skill.RANGED, 84).canWear(bow));
		assertTrue(all99But(Skill.RANGED, 85).canWear(bow));
	}

	@Test
	@DisplayName("the scythe of vitur, in every form, asks for 80 Attack and 90 Strength")
	void scythe() {
		assertEquals(6, rows("scythe of vitur", "attack", 80));
		rows("scythe of vitur", "strength", 90);
	}

	@Test
	@DisplayName("the Ghrazi rapier and the Inquisitor's mace ask for 80 Attack, the dragon hunter lance for 78")
	void meleeTier() {
		assertEquals(2, rows("ghrazi rapier", "attack", 80));
		rows("inquisitor's mace", "attack", 80);
		rows("dragon hunter lance", "attack", 78);
	}

	@Test
	@DisplayName("the Sanguinesti staff asks for 82 Magic, the Kodai wand for 80, the trident of the swamp for 78")
	void magicTier() {
		assertEquals(4, rows("sanguinesti staff", "magic", 82));
		rows("kodai wand", "magic", 80);
		assertEquals(8, rows("trident of the swamp", "magic", 78));
	}

	@Test
	@DisplayName("the nightmare staff asks for 72 Magic, and 82 with an orb; 50 Hitpoints either way")
	void nightmareStaves() {
		assertEquals(72, named("nightmare staff").getRequirements().getSkills().get("magic"));
		for (String orb : new String[]{"harmonised", "volatile", "eldritch"}) {
			rows(orb + " nightmare staff", "magic", 82);
		}
		assertEquals(5, rows("nightmare staff", "hitpoints", 50));
	}

	@Test
	@DisplayName("the dragon hunter crossbow, in every form, asks for 70 Ranged")
	void dragonHunterCrossbow() {
		assertEquals(3, rows("dragon hunter crossbow", "ranged", 70));
	}

	@Test
	@DisplayName("what the rebalance left alone is left alone: trident of the seas 75, toxic blowpipe 75, elder maul 75 and 75")
	void untouched() {
		rows("trident of the seas", "magic", 75);
		assertEquals(75, named("toxic blowpipe").getRequirements().getSkills().get("ranged"));
		assertEquals(75, named("elder maul").getRequirements().getSkills().get("attack"));
		assertEquals(75, named("elder maul").getRequirements().getSkills().get("strength"));
	}

	@Test
	@DisplayName("the blade of Saeldor and the bow of Faerdhinen already asked for 80")
	void alreadyRight() {
		rows("blade of saeldor", "attack", 80);
		rows("bow of faerdhinen", "ranged", 80);
	}
}
