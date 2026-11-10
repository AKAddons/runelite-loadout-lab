package com.ll.render;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-11-05: "a loadout gives 50k risk while it is
 * actually 150k" - the card's Risk line adds the player's Carried
 * value to what the worn set drops.
 */
class RiskLineTest {

	private static Map<String, Object> risk(long gp) {
		Map<String, Object> node = new HashMap<>();
		node.put("riskGp", gp);
		return node;
	}

	private static Map<String, Object> params(int carried) {
		Map<String, Object> params = new HashMap<>();
		params.put("carriedGp", carried);
		return params;
	}

	@Test
	@DisplayName("the Risk line is the worn set's loss plus the carried value")
	void riskLineAddsTheCarriedValue() {
		assertEquals(150_000, ResultCards.riskShown(risk(50_000), params(100_000)));
	}

	@Test
	@DisplayName("with nothing carried the Risk line is the worn set's loss")
	void riskLineAloneWhenNothingCarried() {
		assertEquals(50_000, ResultCards.riskShown(risk(50_000), params(0)));
		assertEquals(50_000, ResultCards.riskShown(risk(50_000), new HashMap<>()));
	}

	@Test
	@DisplayName("a risk past the int range shows capped, never wrapped")
	void riskLineSaturates() {
		assertEquals(Integer.MAX_VALUE, ResultCards.riskShown(risk(Integer.MAX_VALUE), params(100_000)));
	}
}
