package com.ll.data;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Teammate drains (field report 2026-11-25: "i cant seem to find def
 * reduction ... it might not be clear for raids where i dont have ralos
 * but my team mate does"). The numbers below are worked by hand from the
 * official calculator's DefenceReduction.ts: its order, its truncation,
 * its floors.
 */
class TeamDrainsTest {
	/** Not a demon, no floor: Defence 200, Magic 100 unless a test says otherwise. */
	private static Monster dummy(int defence, int magic, String... attributes) {
		return new Monster(1, "Test dummy", "", 100, 500, defence, magic, null, List.of(attributes));
	}

	private static Monster withLevels(int id, int defence, int magic, int attack, int strength) {
		var offence = new MonsterOffence(attack, strength, 1, 1, 0, 0, 0, 0, 0, 0, 4, List.of());
		return new Monster(id, "Test dummy", "", 100, 500, 1, defence, magic, 0, null, offence, List.of(), false, "", 0);
	}

	@Test
	@DisplayName("no spec, a blank spec and junk leave the monster untouched")
	void nothingToApply() {
		Monster mob = dummy(200, 100);
		assertSame(mob, TeamDrains.apply(mob, null));
		assertSame(mob, TeamDrains.apply(mob, ""));
		assertSame(mob, TeamDrains.apply(mob, "dwh:0,nonsense,dwh:x"));
		assertNull(TeamDrains.apply(null, "dwh:1"));
	}

	@Test
	@DisplayName("the spec reads the calculator's own keys and drops zeroes and junk")
	void parsesTheSpec() {
		assertEquals(Map.of("dwh", 2, "vulnerability", 1), TeamDrains.parse("dwh:2,bgs:0,x,elderMaul:abc,vulnerability:1"));
		assertTrue(TeamDrains.parse(null).isEmpty());
	}

	@Test
	@DisplayName("each warhammer hit takes 30% of the defence that is left")
	void warhammerCompounds() {
		assertEquals(140, TeamDrains.apply(dummy(200, 100), "dwh:1").defence);
		assertEquals(98, TeamDrains.apply(dummy(200, 100), "dwh:2").defence);
	}

	@Test
	@DisplayName("an elder maul hit takes 35%, and lands before the warhammer whatever order the spec names them")
	void elderMaulGoesFirst() {
		assertEquals(130, TeamDrains.apply(dummy(200, 100), "elderMaul:1").defence);
		assertEquals(91, TeamDrains.apply(dummy(200, 100), "dwh:1,elderMaul:1").defence);
	}

	@Test
	@DisplayName("vulnerability takes a tenth; the accursed sceptre takes 15% of defence and magic and replaces it")
	void vulnerabilityOrAccursed() {
		Monster vulnerable = TeamDrains.apply(dummy(200, 100), "vulnerability:1");
		assertEquals(180, vulnerable.defence);
		assertEquals(100, vulnerable.magic, "vulnerability leaves magic alone");

		Monster accursed = TeamDrains.apply(dummy(200, 100), "vulnerability:1,accursed:1");
		assertEquals(170, accursed.defence, "the sceptre's 15%, not 15% and then 10%");
		assertEquals(85, accursed.magic);
	}

	@Test
	@DisplayName("arclight takes a twentieth of BASE defence plus one per hit, a tenth on a demon; emberlight three twentieths")
	void demonbaneSpecs() {
		assertEquals(178, TeamDrains.apply(dummy(200, 100), "arclight:2").defence);
		assertEquals(158, TeamDrains.apply(dummy(200, 100, "demon"), "arclight:2").defence);
		assertEquals(169, TeamDrains.apply(dummy(200, 100, "demon"), "emberlight:1").defence);
		assertEquals(189, TeamDrains.apply(dummy(200, 100), "emberlight:1").defence, "off a demon both take a twentieth");
		assertEquals(119, TeamDrains.apply(dummy(200, 100, "demon"), "dwh:1,arclight:1").defence,
			"after a warhammer the arclight still measures off the base 200");
	}

	@Test
	@DisplayName("each ralos hit takes an eighth of the target's magic level, read after the sceptre lowered it")
	void ralosReadsMagic() {
		assertEquals(126, TeamDrains.apply(dummy(200, 300), "tonalztic:2").defence);
		assertEquals(139, TeamDrains.apply(dummy(200, 300), "accursed:1,tonalztic:1").defence);
	}

	@Test
	@DisplayName("godsword damage comes off defence, then spills into strength, attack and magic")
	void godswordSpills() {
		Monster dented = TeamDrains.apply(withLevels(1, 50, 100, 10, 20), "bgs:40");
		assertEquals(10, dented.defence);
		assertEquals(100, dented.magic, "nothing spills while defence is above 0");

		Monster emptied = TeamDrains.apply(withLevels(1, 50, 100, 10, 20), "bgs:100");
		assertEquals(0, emptied.defence);
		assertEquals(80, emptied.magic, "100 less 50 defence, 20 strength and 10 attack leaves 20 for magic");

		Monster stopped = TeamDrains.apply(withLevels(1, 50, 100, 10, 60), "bgs:100");
		assertEquals(100, stopped.magic, "a skill that does not reach 0 stops the spill");
	}

	@Test
	@DisplayName("a floored boss stops at its floor: Nex at 250, Verzik not at all")
	void floorsHold() {
		// Ids as defence_floors.json carries them (Nex 11278, floor 250; Verzik 8370, undrainable).
		Monster nex = TeamDrains.apply(withLevels(11278, 260, 230, 300, 300), "dwh:3,bgs:200");
		assertEquals(250, nex.defence);
		assertEquals(230, nex.magic, "a godsword stopped by the floor spills nowhere");
		assertEquals(200, TeamDrains.apply(withLevels(8370, 200, 100, 300, 300), "dwh:2,elderMaul:2").defence);
	}

	@Test
	@DisplayName("the drains ride the monster: copies keep them, and a drained monster is never drained twice")
	void drainsRideTheMonster() {
		Monster drained = TeamDrains.apply(dummy(200, 100), "accursed:1,dwh:1");
		assertEquals("accursed:1,dwh:1", drained.team);
		Monster copy = drained.withDefence(50);
		assertEquals(85, copy.magic, "our own spec's drain keeps the team's lowered magic");
		assertEquals("accursed:1,dwh:1", copy.team);
		assertSame(drained, TeamDrains.apply(drained, "accursed:1,dwh:1"));
	}

	@Test
	@DisplayName("a drained ToA row keeps its raid level")
	void raidLevelSurvives() {
		assertEquals(300, TeamDrains.apply(dummy(200, 100).withToaInvocation(300), "dwh:1").toaLevel());
	}
}
