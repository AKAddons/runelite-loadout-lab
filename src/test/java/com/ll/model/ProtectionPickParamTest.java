package com.ll.model;

import com.ll.data.DataService;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Andrew 2026-12-09: "i can set my offensive prayer to none but i can't set
 * my defensive prayer to none". The pick is a page param, noProtect, set from
 * the card's damage-taken line and carried to the search.
 */
class ProtectionPickParamTest {
	@Test
	@DisplayName("the protection prayer is assumed by default")
	void offByDefault() {
		PageState state = new PageState();
		assertEquals(Boolean.FALSE, state.pn().get("noProtect"));
		assertFalse(state.computeParams().noProtect);
	}

	@Test
	@DisplayName("a None pick reaches the search's settings")
	void pickReachesTheSearch() {
		PageState state = new PageState();
		assertTrue(state.setParam("noProtect", true));
		assertEquals(Boolean.TRUE, state.pn().get("noProtect"));
		assertTrue(state.computeParams().noProtect);
	}

	@Test
	@DisplayName("the pick is a command with an undo, and it changes what is computed, not only what is shown")
	void pickIsACommand() {
		Engine engine = new Engine(new DataService().load(), new PageState(), (m, p, onDone) -> { }, new CompanionLink());
		assertTrue(engine.execute("set-param", Map.of("param", "noProtect", "value", true)));
		assertTrue(engine.state.computeParams().noProtect);
		assertFalse(PageState.isViewParam("noProtect"), "a view param would republish without a new search");
		assertTrue(engine.execute("undo", Map.of()));
		assertFalse(engine.state.computeParams().noProtect);
	}
}
