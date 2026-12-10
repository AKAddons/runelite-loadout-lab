package com.ll.render;

import com.google.gson.Gson;
import com.ll.engine.Incoming.Taken;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Page fixtures for the render tests. pages.txt holds whole pages as JSON
 * ("##### name" lines, then a page), written by the model golden. Since
 * ADR-0010 a page carries some of the search's own result objects where it
 * used to carry string-keyed copies of them, and JSON cannot: reviving a
 * fixture puts those objects back, each from the fields the golden wrote.
 *
 * <p>One row per typed node, added as its slice of the page is converted:
 * a card's "incoming" is an {@link Taken} (a ship's "incoming" is still a
 * map, told apart by its "keel").
 */
final class Pages {
	private static final Gson GSON = new Gson();

	private Pages() {
	}

	/** Every fixture page by scenario name, typed nodes revived. */
	static Map<String, Map<String, Object>> scenarios() throws Exception {
		Map<String, Map<String, Object>> out = new LinkedHashMap<>();
		try (java.io.InputStream in = Pages.class.getResourceAsStream("pages.txt")) {
			if (in == null) {
				throw new AssertionError("pages.txt fixture missing");
			}
			String name = null;
			for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
				if (line.startsWith("#####")) {
					name = line.substring(5).trim();
				} else if (!line.isBlank() && name != null) {
					out.put(name, revive(GSON.fromJson(line, Map.class)));
					name = null;
				}
			}
		}
		if (out.isEmpty()) {
			throw new AssertionError("no scenarios parsed from the fixture");
		}
		return out;
	}

	/** The node itself, its typed nodes put back in place. */
	@SuppressWarnings("unchecked")
	static <T> T revive(T node) {
		if (node instanceof Map) {
			for (Map.Entry<String, Object> entry : ((Map<String, Object>) node).entrySet()) {
				Object value = entry.getValue();
				if ("incoming".equals(entry.getKey()) && value instanceof Map && !((Map<?, ?>) value).containsKey("keel")) {
					entry.setValue(taken((Map<String, Object>) value));
				} else {
					revive(value);
				}
			}
		} else if (node instanceof List) {
			((List<Object>) node).forEach(Pages::revive);
		}
		return node;
	}

	/** A damage-taken result from its fields by name (tot, unprayed, protectPrayer, coverage, gaps, ...). */
	static Taken taken(Map<String, Object> fields) {
		Taken taken = GSON.fromJson(GSON.toJsonTree(fields), Taken.class);
		if (taken.gaps == null) {
			taken.gaps = List.of();
		}
		if (taken.threats == null) {
			taken.threats = List.of();
		}
		return taken;
	}
}
