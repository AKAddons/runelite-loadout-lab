package com.ll.model;

import com.ll.data.DataService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("the Worn seat")
class WornSeatTest {
	@Test
	@DisplayName("a failed compute's empty results still publish with Worn selected")
	void emptyResultsDoNotThrow() throws Exception {
		Engine engine = new Engine(new DataService().load(), new PageState(), (m, p, onDone) -> { }, new CompanionLink());
		engine.state.setParam("viewingWorn", true);
		engine.lastPerMob = List.of(Map.of());
		assertEquals(List.of(Map.of()), engine.shownPicks());
	}
}
