package com.ll.model;

import com.ll.data.DataService;
import com.ll.data.Monster;
import com.ll.data.Tables;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Teammate drains as a page param (field report 2026-11-25: "it might not
 * be clear for raids where i dont have ralos but my team mate does"): the
 * Team row sets "team", and every compute then prices the drained target.
 */
class TeamDrainsParamTest {
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static final class CaptureLink extends CompanionLink {
		Map<String, Object> published;

		@Override
		public void publishPage(Map page) {
			published = page;
		}
	}

	private static CommandEngine engine(PageState state, AtomicReference<Monster> computed, CaptureLink link) {
		CommandEngine engine = new CommandEngine(data, state, (mob, p, onDone) -> computed.set(mob), link);
		engine.setRosterCompute((mobs, p, onDone) -> computed.set(mobs.get(0)));
		return engine;
	}

	@Test
	@DisplayName("no teammate drains by default")
	void offByDefault() {
		assertEquals("", new PageState().pn().get("team"));
	}

	@Test
	@DisplayName("the param keeps one spelling: keys in order, zeroes and junk dropped")
	void paramIsCleaned() {
		PageState state = new PageState();
		assertTrue(state.setParam("team", "elderMaul:1,dwh:2,bgs:0,rubbish"));
		assertEquals("dwh:2,elderMaul:1", state.pn().get("team"));
		assertTrue(state.setParam("team", "dwh:0"));
		assertEquals("", state.pn().get("team"));
	}

	@Test
	@DisplayName("with two warhammer hits set, the search computes against the drained monster")
	void computeSeesTheDrainedMonster() {
		PageState state = new PageState();
		AtomicReference<Monster> computed = new AtomicReference<>();
		CommandEngine engine = engine(state, computed, new CaptureLink());
		assertTrue(engine.execute("select", Map.of("query", "general graardor")));
		int base = state.mob().defence;
		assertEquals(base, computed.get().defence, "a plain search fights the full Defence");

		assertTrue(engine.execute("set-param", Map.of("param", "team", "value", "dwh:2")));
		int once = base - base * 3 / 10;
		assertEquals(once - once * 3 / 10, computed.get().defence);
		assertEquals("dwh:2", computed.get().team);
		assertEquals(base, state.mob().defence, "the selected row itself is never changed");
	}

	@Test
	@DisplayName("the Team chip's hover says what the drains did to the shown mob, and nothing with none set")
	void hoverNote() {
		PageState state = new PageState();
		CommandEngine engine = engine(state, new AtomicReference<>(), new CaptureLink());
		assertTrue(engine.execute("select", Map.of("query", "general graardor")));
		assertNull(engine.teamNote());

		assertTrue(engine.execute("set-param", Map.of("param", "team", "value", "accursed:1")));
		Monster mob = state.mob();
		assertEquals("Defence " + mob.defence + " -> " + mob.defence * 17 / 20
			+ ", Magic " + mob.magic + " -> " + mob.magic * 17 / 20, engine.teamNote());
	}

	@Test
	@DisplayName("the F2P lock vetoes the drains without clearing them")
	void f2pLockVetoes() {
		PageState state = new PageState();
		AtomicReference<Monster> computed = new AtomicReference<>();
		CommandEngine engine = engine(state, computed, new CaptureLink());
		assertTrue(engine.execute("select", Map.of("query", "general graardor")));
		assertTrue(engine.execute("set-param", Map.of("param", "team", "value", "dwh:2")));
		assertTrue(engine.execute("set-param", Map.of("param", "f2pOnly", "value", true)));
		assertEquals(state.mob().defence, computed.get().defence);
		assertEquals("dwh:2", state.pn().get("team"), "unticking F2P brings them straight back");
	}

	@Test
	@DisplayName("a new search clears the drains: they belong to the fight they were set for")
	void newSearchClears() {
		PageState state = new PageState();
		AtomicReference<Monster> computed = new AtomicReference<>();
		CommandEngine engine = engine(state, computed, new CaptureLink());
		assertTrue(engine.execute("select", Map.of("query", "general graardor")));
		assertTrue(engine.execute("set-param", Map.of("param", "team", "value", "dwh:2")));

		assertTrue(engine.execute("select", Map.of("query", "abyssal demon")));
		assertEquals("", state.pn().get("team"));
		assertEquals(state.mob().defence, computed.get().defence);

		assertTrue(engine.execute("undo", Map.of()));
		assertEquals("dwh:2", state.pn().get("team"), "going back to the fight brings its drains back");
	}

	@Test
	@DisplayName("a raid group is drained row by row")
	void rosterIsDrained() {
		PageState state = new PageState();
		AtomicReference<Monster> computed = new AtomicReference<>();
		CommandEngine engine = engine(state, computed, new CaptureLink());
		assertTrue(engine.execute("select", Map.of("query", "chambers of xeric")));
		List<Monster> roster = state.rmobs();
		assertNotNull(roster, "Chambers of Xeric resolves to a group");
		assertTrue(engine.execute("set-param", Map.of("param", "team", "value", "vulnerability:1")));
		assertEquals("vulnerability:1", computed.get().team);
		assertEquals(roster.get(0).defence * 9 / 10, computed.get().defence);
	}
}
