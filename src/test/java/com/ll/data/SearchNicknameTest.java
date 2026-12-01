package com.ll.data;

import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A nickname adds its monster to the list, it does not replace the list
 * (field report 2026-11-30: "sara" showed Commander Zilyana alone and
 * Sarachnis was gone).
 */
class SearchNicknameTest {
	private static Tables data;

	@BeforeAll
	static void load() {
		data = new DataService().load();
	}

	private static List<String> names(String query) {
		return data.searchMonsters(query, 25).stream().map(Mob::getName).collect(Collectors.toList());
	}

	@Test
	@DisplayName("'sara' lists Commander Zilyana first and Sarachnis under her")
	void saraKeepsSarachnis() {
		List<String> found = names("sara");
		assertEquals("Commander Zilyana", found.get(0), found.toString());
		assertTrue(found.contains("Sarachnis"), found.toString());
		assertTrue(found.contains("Saradomin priest"), found.toString());
	}

	@Test
	@DisplayName("'zam', 'arma', 'bandos' and 'duke' keep what their letters match under the nickname's monster")
	void otherNicknamesKeepTheirMatches() {
		assertEquals("K'ril Tsutsaroth", names("zam").get(0));
		assertTrue(names("zam").contains("Zamorak warrior"), names("zam").toString());
		assertEquals("Kree'arra", names("arma").get(0));
		assertTrue(names("arma").contains("Armadylean guard"), names("arma").toString());
		assertEquals("General Graardor", names("bandos").get(0));
		assertTrue(names("bandos").contains("Bandosian guard"), names("bandos").toString());
		assertEquals("Duke Sucellus", names("duke").get(0));
		assertTrue(names("duke").contains("Duke (monkey)"), names("duke").toString());
	}

	@Test
	@DisplayName("a nickname whose letters match nothing else lists its monster alone")
	void aNicknameAlone() {
		assertEquals(List.of("Kalphite Queen"), names("kq").stream().distinct().collect(Collectors.toList()));
		assertEquals(List.of("Thermonuclear smoke devil"), names("thermy"));
	}

	@Test
	@DisplayName("no row is listed twice when the nickname and the letters match the same monster")
	void noRowTwice() {
		for (String query : new String[]{"duke", "sara", "saradomin", "zamorak", "colosseum"}) {
			List<String> rows = data.searchMonsters(query, 25).stream()
				.map(m -> m.getId() + "|" + m.getName() + "|" + m.getVersion()).collect(Collectors.toList());
			assertEquals(rows.size(), new HashSet<>(rows).size(), query + ": " + rows);
		}
	}

	@Test
	@DisplayName("the limit still holds: one row asked for is the nickname's monster")
	void limitHolds() {
		List<Mob> one = data.searchMonsters("sara", 1);
		assertEquals(1, one.size());
		assertEquals("Commander Zilyana", one.get(0).getName());
		assertEquals(3, data.searchMonsters("zam", 3).size());
	}
}
