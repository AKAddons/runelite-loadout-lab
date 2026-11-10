package com.ll.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-11-05: "a loadout gives 50k risk while it is
 * actually 150k". The risk priced worn gear only; ammo, runes, food and
 * potions drop to the killer too, and the engine holds no quantity for
 * any of them. The Carried chip is the player's own figure for what
 * rides in the inventory: it comes off the cap the worn set may spend.
 */
class CarriedValueTest {

	private static PageState cappedWilderness(int cap) {
		PageState state = new PageState();
		state.setParam("inWilderness", true);
		state.setParam("riskBudgetGp", cap);
		return state;
	}

	@Test
	@DisplayName("nothing is carried by default and the cap is the whole budget")
	void nothingCarriedByDefault() {
		PageState state = cappedWilderness(1_000_000);
		assertEquals(0, state.pn().get("carriedGp"));
		assertEquals(1_000_000, state.computeParams().riskBudgetGp);
	}

	@Test
	@DisplayName("the carried value comes off what the worn set may risk")
	void carriedComesOffTheCap() {
		PageState state = cappedWilderness(1_000_000);
		state.setParam("carriedGp", 200_000);
		assertEquals(800_000, state.computeParams().riskBudgetGp);
		assertEquals(3, state.computeParams().maxTr, "the kept items are untouched");
	}

	@Test
	@DisplayName("carrying more than the cap leaves the worn set nothing to risk")
	void carriedOverTheCapLeavesZero() {
		PageState state = cappedWilderness(100_000);
		state.setParam("carriedGp", 150_000);
		assertEquals(0, state.computeParams().riskBudgetGp);
	}

	@Test
	@DisplayName("a negative carried value reads as none")
	void negativeCarriedIsNone() {
		PageState state = cappedWilderness(100_000);
		state.setParam("carriedGp", -5);
		assertEquals(0, state.pn().get("carriedGp"));
		assertEquals(100_000, state.computeParams().riskBudgetGp);
	}

	@Test
	@DisplayName("a carried value with no cap set constrains nothing")
	void carriedWithoutACapIsUnconstrained() {
		PageState state = new PageState();
		state.setParam("inWilderness", true);
		state.setParam("carriedGp", 150_000);
		assertEquals(-1, state.computeParams().maxTr);
	}
}
