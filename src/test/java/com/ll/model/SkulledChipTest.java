package com.ll.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-11-05: the risk cap "doesnt take into account being
 * skulled". The Skulled chip is a page param beside Protect item: it
 * drops the kept items the cap counts on from 3 to 0 (4 to 1).
 */
class SkulledChipTest {

	private static PageState cappedWilderness() {
		PageState state = new PageState();
		state.setParam("inWilderness", true);
		state.setParam("riskBudgetGp", 1_000_000);
		return state;
	}

	@Test
	@DisplayName("nobody is skulled by default")
	void offByDefault() {
		PageState state = cappedWilderness();
		assertEquals(Boolean.FALSE, state.pn().get("skulled"));
		assertEquals(3, state.computeParams().maxTr);
	}

	@Test
	@DisplayName("Skulled under a bound cap keeps no item")
	void skulledKeepsNothing() {
		PageState state = cappedWilderness();
		state.setParam("skulled", true);
		assertEquals(0, state.computeParams().maxTr);
	}

	@Test
	@DisplayName("Skulled with Protect Item keeps one item")
	void skulledWithProtectItemKeepsOne() {
		PageState state = cappedWilderness();
		state.setParam("skulled", true);
		state.setParam("protectItem", true);
		assertEquals(1, state.computeParams().maxTr);
	}

	@Test
	@DisplayName("Skulled with no cap set constrains nothing")
	void skulledWithoutACapIsUnconstrained() {
		PageState state = new PageState();
		state.setParam("inWilderness", true);
		state.setParam("skulled", true);
		assertEquals(-1, state.computeParams().maxTr);
	}

	@Test
	@DisplayName("Skulled away from the Wilderness and PvP worlds constrains nothing")
	void skulledOnTameContentIsIgnored() {
		PageState state = new PageState();
		state.setParam("riskBudgetGp", 1_000_000);
		state.setParam("skulled", true);
		assertEquals(-1, state.computeParams().maxTr);
	}

	@Test
	@DisplayName("Skulled on a PvP world keeps no item, a High Risk world keeps none either way")
	void skulledOnPvpWorlds() {
		PageState pvp = new PageState();
		pvp.setParam("pvpWorld", 1);
		pvp.setParam("riskBudgetGp", 75_000);
		pvp.setParam("skulled", true);
		assertEquals(0, pvp.computeParams().maxTr);

		PageState highRisk = new PageState();
		highRisk.setParam("pvpWorld", 2);
		highRisk.setParam("riskBudgetGp", 75_000);
		highRisk.setParam("skulled", true);
		highRisk.setParam("protectItem", true);
		assertEquals(0, highRisk.computeParams().maxTr);
	}
}
