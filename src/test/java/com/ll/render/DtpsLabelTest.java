package com.ll.render;

import com.ll.engine.Incoming.Taken;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The card's damage-taken line says how much of the monster it covers. */
class DtpsLabelTest {
	/** The search's own result, as the card reads it since ADR-0010. */
	private static Taken incoming(String coverage, double dps, List<String> gaps) {
		Map<String, Object> node = new LinkedHashMap<>();
		node.put("coverage", coverage);
		node.put("tot", dps);
		node.put("unprayed", dps * 2);
		node.put("protectPrayer", "Protect from Melee");
		node.put("gaps", gaps);
		return Pages.taken(node);
	}

	@Test
	@DisplayName("full and curated coverage read as a plain estimate")
	void fullIsPlain() {
		assertEquals("~3.0", ResultCards.dtpsLine(incoming("full", 3.0, List.of()))[0]);
		assertEquals("~3.0", ResultCards.dtpsLine(incoming("curated", 3.0, List.of()))[0]);
	}

	@Test
	@DisplayName("partial coverage is starred and the tooltip names what is not counted")
	void partialIsFlagged() {
		String[] line = ResultCards.dtpsLine(incoming("partial", 3.0, List.of("Dragonfire")));
		assertEquals("~3.0*", line[0]);
		assertTrue(line[1].contains("Not counted: Dragonfire"), line[1]);
	}

	@Test
	@DisplayName("with the helpful prayer above the Prayer level, the tooltip names it instead of saying none helps")
	void lowPrayerIsExplained() {
		Taken node = incoming("full", 3.0, List.of());
		node.protectPrayer = null;
		assertTrue(ResultCards.dtpsLine(node)[1].startsWith("No protection prayer helps"), ResultCards.dtpsLine(node)[1]);
		node.low = "Protect from Melee";
		assertTrue(ResultCards.dtpsLine(node)[1].startsWith("Protect from Melee is above your Prayer level"),
			ResultCards.dtpsLine(node)[1]);
	}

	private static Map<String, Object> trade(String mode, int dpsLoss, int dmgCut, String reason) {
		Map<String, Object> node = new LinkedHashMap<>();
		node.put("mode", mode);
		node.put("dpsLossPct", dpsLoss);
		node.put("dmgCutPct", dmgCut);
		node.put("reason", reason);
		return node;
	}

	@Test
	@DisplayName("a defensive mode shows its DPS cost and damage cut, or why it kept Max DPS")
	void modeLine() {
		assertEquals("Tanky: -12% DPS, -40% damage taken",
			ResultCards.modeLine(trade("TANKY", 12, 40, null)));
		assertEquals("Balanced: kept Max DPS (partial damage data)",
			ResultCards.modeLine(trade("BALANCED", 0, 0, "partial damage data")));
		assertNull(ResultCards.modeLine(null));
	}

	@Test
	@DisplayName("no coverage reads as unknown, never as safe")
	void noneIsUnknown() {
		assertEquals("DTPS: ?", ResultCards.dtpsLine(incoming("none", 0, List.of("All")))[0]);
	}
}
