package com.ll.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The contract's transport rules (docs/COMPANION_CONTRACT.md): pages
 * are versioned, serialization is canonical and deterministic, and
 * non-JSON-safe values fail loudly instead of leaking classes across
 * the classloader seam.
 */
class ModelShapeTest {
	@Test
	@DisplayName("every page carries the contract version")
	void pageCarriesVersion() {
		Map<String, Object> page = RenderModel.page(List.of());
		assertEquals(RenderModel.VERSION, page.get("v"));
		assertTrue(Json.write(page).startsWith("{\"v\":" + RenderModel.VERSION));
	}

	@Test
	@DisplayName("canonical JSON is byte-stable and escapes strictly")
	void canonicalAndEscaped() {
		Map<String, Object> node = new LinkedHashMap<>();
		node.put("name", "Rada's \"blessing\"\n4\\");
		node.put("dps", 9.196969696969697d);
		node.put("hp", 240);
		node.put("none", null);
		node.put("flag", true);
		String once = Json.write(node);
		assertEquals(once, Json.write(node), "same input, same bytes");
		assertEquals("{\"name\":\"Rada's \\\"blessing\\\"\\n4\\\\\","
			+ "\"dps\":9.196969696969697,\"hp\":240,\"none\":null,\"flag\":true}", once);
	}

	@Test
	@DisplayName("a typed node writes as its fields by name, in the order the class declares them")
	void typedNodesWriteAsFields() {
		com.ll.engine.Incoming.StyleThreat threat = new com.ll.engine.Incoming.StyleThreat("Crush", 2.5, 40, true, false, 0.5, 1);
		assertEquals("{\"hit\":{\"style\":\"Crush\",\"dps\":2.5,\"maxHit\":40,\"modeled\":true,\"blocked\":false,"
			+ "\"share\":0.5,\"prayerFactor\":1.0}}", Json.write(Map.of("hit", threat)));
	}

	@Test
	@DisplayName("values that are neither JSON-safe nor the plugin's own fail loudly")
	void unsafeValuesRejected() {
		assertThrows(IllegalArgumentException.class,
			() -> Json.write(Map.of("bad", new Object())));
		assertThrows(IllegalArgumentException.class,
			() -> Json.write(Map.of("bad", Double.NaN)));
	}
}
