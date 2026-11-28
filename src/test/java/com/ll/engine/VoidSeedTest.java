package com.ll.engine;

import com.ll.data.DataService;
import com.ll.data.Gear;
import com.ll.data.Mob;
import com.ll.data.Slot;
import com.ll.data.Tables;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GitHub issue 18 (2026-11-23): "Max DPS misses Elite Void: the beam prunes
 * the partial set before the 4-piece bonus applies". Void adds nothing until
 * the helm, top, robe and gloves are all on, so in a stocked bank its partial
 * lines fell below the beam cut at the body and legs slots and the full set
 * was never priced.
 */
class VoidSeedTest {
	private static Tables data;
	private static Mob sarachnis;
	// 94 Attack / 95 Strength / 93 Defence under a super combat, 90 Prayer.
	private static final Levels LEVELS = new Levels(113, 114, 111, 99, 99, 90, 99);
	private static final String[] VOID_SET = {"osmumten's fang", "void melee helm", "elite void top", "elite void robe",
		"void knight gloves", "amulet of torture", "fire cape", "dragon defender", "primordial boots", "berserker ring (i)"};
	// A stocked bank: enough bodies, legs, helms and gloves that the beam has to cut.
	private static final String[] BANK = {"helm of neitiznot", "bandos tassets", "mixed hide top", "barrows gloves",
		"dragon chainbody", "rune platebody", "granite body", "proselyte hauberk", "torag's platebody", "dharok's platebody",
		"guthan's platebody", "verac's brassard", "karil's leathertop", "ahrim's robetop", "black d'hide body",
		"dragon platelegs", "obsidian platelegs", "rune platelegs", "proselyte cuisse", "torag's platelegs",
		"dharok's platelegs", "verac's plateskirt", "guthan's chainskirt", "dragon plateskirt", "granite legs",
		"black d'hide chaps", "serpentine helm", "berserker helm", "dharok's helm", "obsidian helmet", "warrior helm",
		"rune full helm", "verac's helm", "torag's helm", "guthan's helm", "dragon med helm", "archer helm", "regen bracelet",
		"combat bracelet", "dragon gloves", "rune gloves", "granite gloves", "adamant gloves", "mithril gloves",
		"black d'hide vambraces", "amulet of fury", "amulet of glory", "amulet of strength", "amulet of power", "dragon boots",
		"rune boots", "granite boots", "climbing boots", "guardian boots", "warrior ring (i)", "ring of suffering (i)",
		"brimstone ring", "ring of wealth", "obsidian cape", "ardougne cloak 4", "mythical cape", "rune defender",
		"dragon kiteshield", "toktz-ket-xil", "abyssal whip", "dragon scimitar", "zamorakian hasta", "abyssal dagger",
		"dragon sword", "leaf-bladed sword"};

	@BeforeAll
	static void load() {
		data = new DataService().load();
		sarachnis = data.searchMonsters("sarachnis", 1).get(0);
	}

	private static Gear gear(String name) {
		return data.getGearItems().stream()
			.filter(g -> g.getNorm().equals(name) && g.isStandardGear() && !data.isVariant(g.getId()))
			.findFirst().orElseThrow(() -> new AssertionError("corpus is missing " + name));
	}

	private static Req request(String... extra) {
		Map<Integer, Integer> owned = new HashMap<>();
		for (String name : VOID_SET) owned.put(gear(name).getId(), 1);
		for (String name : BANK) owned.put(gear(name).getId(), 1);
		for (String name : extra) owned.put(gear(name).getId(), 1);
		return TestRequests.of(sarachnis, Style.MELEE, LEVELS, PrayerBonuses.bestAvailable(LEVELS), null, 0,
			CandidateMode.OWNED_ONLY, true, false, new Owned(owned, true), 5);
	}

	private static Result handBuilt(Req req) {
		var worn = new EnumMap<Slot, Gear>(Slot.class);
		for (String name : VOID_SET) worn.put(gear(name).getSlot(), gear(name));
		return new Calc().calculate(req, new Kit(worn));
	}

	@Test
	@DisplayName("a stocked bank whose best body is a Mixed hide top: the search finds the full Elite Void set, which out-damages it")
	void theFullVoidSetIsPriced() {
		Req req = request();
		List<Result> out = new Optimizer().optimize(data, req);
		Result top = out.get(0);
		assertEquals(handBuilt(req).getDps(), top.getDps(), 1e-9, "the top set is as good as full Void: " + top.getKit().items());
		for (String piece : new String[]{"void melee helm", "elite void top", "elite void robe", "void knight gloves"}) {
			assertTrue(top.getKit().items().contains(gear(piece)), "wears the " + piece + ": " + top.getKit().items());
		}
	}

	@Test
	@DisplayName("with a Bandos chestplate in the bank the strength set still wins: the Void line competes on its numbers, it is not forced")
	void voidOnlyWinsOnDps() {
		Req req = request("bandos chestplate");
		Result top = new Optimizer().optimize(data, req).get(0);
		assertTrue(top.getDps() > handBuilt(req).getDps(), "the chestplate set out-damages Void: " + top.getDps());
		assertTrue(top.getKit().items().contains(gear("bandos chestplate")), "wears the chestplate: " + top.getKit().items());
	}
}
