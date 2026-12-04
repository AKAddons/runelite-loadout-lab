package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.MaxHits;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Stats;
import com.ll.data.Tables;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-11-25 (Sarachnis): "Tanky gives me the exact same set
 * as Max DPS ... with zero magic defence. In practice the boss barely
 * hurts me because I pray melee, but the magic Spawn of Sarachnis hits me
 * a lot, and that is where the defence would actually matter." She had no
 * curated sheet, her spawns were never part of her damage, and the card
 * still said the number covered everything.
 * <p>Wiki (read 2026-12-04): two spawns at 66% and again at 33% health,
 * one melee (max 13) and one magic (max 11), alive until killed or she
 * dies; pray melee or missiles as she attacks. Andrew's call the same
 * day: the spawns are left alive.
 */
class SarachnisSpawnsTest {
	private static Tables data;
	private static Mob sarachnis;

	@BeforeAll
	static void load() {
		data = new DataService().load();
		sarachnis = data.searchMonsters("sarachnis", 1).get(0);
		assertEquals("Sarachnis", sarachnis.getName());
	}

	private static Mob spawn(String version) {
		for (Mob mob : data.getMonsters()) {
			if ("Spawn of Sarachnis".equals(mob.getName()) && version.equals(mob.getVersion())) {
				return mob;
			}
		}
		throw new AssertionError("no Spawn of Sarachnis (" + version + ")");
	}

	private static Kit armour(int melee, int magic, int ranged) {
		Gear body = new Gear(1, "Test platebody", "", Slot.BODY, "", 0,
			false, true, true, true, 0,
			Stats.ZERO,
			new Stats(melee, melee, melee, magic, ranged, 0, 0, 0, 0),
			Stats.ZERO, null);
		return new Kit(Map.of(Slot.BODY, body));
	}

	private static BossOverrides.Attack row(String name) {
		for (BossOverrides.Attack attack : BossOverrides.overridesFor(sarachnis).getAttacks()) {
			if (attack.getName().equals(name)) {
				return attack;
			}
		}
		throw new AssertionError("no " + name + " row on Sarachnis");
	}

	private static Incoming.StyleThreat threat(Incoming.Taken taken, String label) {
		for (Incoming.StyleThreat t : taken.threats) {
			if (t.style.toLowerCase(Locale.ROOT).startsWith(label.toLowerCase(Locale.ROOT))) {
				return t;
			}
		}
		throw new AssertionError("no " + label + " among " + taken.threats.size() + " threats");
	}

	@Test
	@DisplayName("the spawn rows carry the spawns' own sheets: level, bonus, max hit and speed as the monster data has them")
	void spawnRowsMatchTheCorpus() {
		Mob mage = spawn("Level 68");
		BossOverrides.Attack magic = row("Spawn (magic)");
		assertEquals("magic", magic.getStyle());
		assertEquals(mage.offence.mag, magic.getLevel());
		assertEquals(mage.offence.magicBonus, magic.getBonus());
		assertEquals(mage.offence.listedMaxHits.of(MaxHits.Family.GENERAL), magic.getMaxHit());
		assertEquals(mage.offence.speedTicks, magic.getSpeedTicks());

		Mob bruiser = spawn("Level 107");
		BossOverrides.Attack melee = row("Spawn (melee)");
		assertEquals("crush", melee.getStyle());
		assertEquals(bruiser.offence.attackLevel, melee.getLevel());
		assertEquals(bruiser.offence.attackBonus, melee.getBonus());
		assertEquals(bruiser.offence.listedMaxHits.of(MaxHits.Family.GENERAL), melee.getMaxHit());
		assertEquals(bruiser.offence.speedTicks, melee.getSpeedTicks());
	}

	@Test
	@DisplayName("a spawn rolls its own stats, not Sarachnis': the magic spawn's rate is its 100 Magic against your magic defence")
	void aSpawnRollsItsOwnStats() {
		Kit kit = armour(0, 40, 0);
		Incoming.Taken taken = Incoming.calculate(sarachnis, kit, 99, 99, 0);
		long defenceRoll = (long) Incoming.magicEffectiveLevel(99, 99) * (40 + 64);
		double own = Incoming.accuracy(Incoming.npcRoll(100, 0), defenceRoll) * (11 / 2.0) / (4 * 0.6);
		double hers = Incoming.accuracy(Incoming.npcRoll(sarachnis.offence.mag, sarachnis.offence.magicBonus), defenceRoll)
			* (11 / 2.0) / (4 * 0.6);
		assertNotEquals(own, hers, 1e-6, "the fixture must tell the two rolls apart");
		assertEquals(own, threat(taken, "Spawn (magic)").dps, 1e-9);
	}

	@Test
	@DisplayName("the spawns are left alive: the pair from 66% and the pair from 33% count for 0.99 of the fight each kind")
	void spawnsCountFromTheirHealthMarks() {
		assertEquals(0.99, row("Spawn (magic)").getShare(), 1e-9);
		assertEquals(0.99, row("Spawn (melee)").getShare(), 1e-9);
	}

	@Test
	@DisplayName("Protect from Melee stops her melee and the melee spawn, her ranged is prayed on cue: what lands is the magic spawn")
	void onlyTheMagicSpawnLands() {
		Incoming.Taken taken = Incoming.calculate(sarachnis, armour(150, 0, 150), 99, 99, 0);
		assertEquals("Protect from Melee", taken.protectPrayer);
		assertEquals("curated", taken.coverage);
		assertTrue(taken.fullyModeled);
		Incoming.StyleThreat magic = threat(taken, "Spawn (magic)");
		assertFalse(magic.blocked);
		assertTrue(threat(taken, "Spawn (melee)").blocked);
		assertTrue(threat(taken, "Melee").blocked);
		assertTrue(threat(taken, "Ranged").style.contains("prayed on cue"), threat(taken, "Ranged").style);
		assertEquals(magic.dps * 0.99, taken.tot, 1e-9);
		assertTrue(taken.tot > 0.5, "an unarmoured mage defence takes real damage: " + taken.tot);
	}

	@Test
	@DisplayName("magic defence is what lowers damage taken at Sarachnis; melee and ranged defence change nothing once prayed")
	void magicDefenceIsWhatMatters() {
		double bare = Incoming.calculate(sarachnis, armour(0, 0, 0), 99, 99, 0).tot;
		double magicTank = Incoming.calculate(sarachnis, armour(0, 150, 0), 99, 99, 0).tot;
		double meleeTank = Incoming.calculate(sarachnis, armour(300, 0, 300), 99, 99, 0).tot;
		assertTrue(magicTank < bare * 0.6, bare + " -> " + magicTank);
		assertEquals(bare, meleeTank, 1e-9);
	}
}
