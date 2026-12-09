package com.ll.render;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

// Andrew 2026-12-09: the theme's moods are "80% the regular / 10% galaxy / 10% gielinor games" (they were
// regular 45, Gielinor Games 45, universe 10 on 2026-12-07). Since 2026-12-07: with no holiday a search
// with no art plays the theme and a boss plays its own art 75 / the theme 25; on a holiday a search with no art
// plays the holiday 80 / the theme 20 and a boss the holiday 20 / its own art 80.
class MoodShareTest {
	// How many of the hundred rolls land on a pool.
	private static long share(String boss, String season, String pool) {
		return IntStream.range(0, 100).filter(roll -> pool.equals(AsciiLoader.share(boss, season, roll))).count();
	}

	private static long mood(String pool, int size, int index) {
		return IntStream.range(0, 100).filter(roll -> AsciiLoader.mood(pool, size, roll) == index).count();
	}

	@Test
	@DisplayName("with no holiday a search with no art always plays the theme")
	void plainDayNoArt() {
		assertEquals(100, share(null, "flask", "flask"));
	}

	@Test
	@DisplayName("with no holiday a boss plays its own art 75 times in 100 and the theme the other 25")
	void plainDayBoss() {
		assertEquals(75, share("vorkath", "flask", "vorkath"));
		assertEquals(25, share("vorkath", "flask", "flask"));
	}

	@Test
	@DisplayName("on a holiday a search with no art plays the holiday 80 times in 100 and the theme the other 20")
	void holidayNoArt() {
		assertEquals(80, share(null, "christmas", "christmas"));
		assertEquals(20, share(null, "christmas", "flask"));
	}

	@Test
	@DisplayName("on a holiday a boss plays its own art 80 times in 100, the holiday 20, and never the theme")
	void holidayBoss() {
		assertEquals(80, share("vorkath", "christmas", "vorkath"));
		assertEquals(20, share("vorkath", "christmas", "christmas"));
		assertEquals(0, share("vorkath", "christmas", "flask"));
	}

	@Test
	@DisplayName("the theme plays the lab 80 times in 100, the couch 10 and the voyage 10, in the order its file holds them")
	void themeMoods() throws Exception {
		List<String> names = Files.readAllLines(new File("src/main/resources/com/ll/render/moods/flask.txt").toPath()).stream()
			.filter(line -> line.startsWith("==")).collect(Collectors.toList());
		assertEquals(List.of("==flask a night in", "==flask the lab", "==flask the long way home"), names, "the shares go by position");
		assertEquals(10, mood("flask", 3, 0), "the couch: Gielinor Games");
		assertEquals(80, mood("flask", 3, 1), "the lab: the regular one");
		assertEquals(10, mood("flask", 3, 2), "the voyage: the galaxy");
	}

	@Test
	@DisplayName("any other pool's moods share evenly, and a roll never points past the pool")
	void otherPools() {
		assertEquals(50, mood("crab", 2, 0));
		assertEquals(50, mood("crab", 2, 1));
		assertEquals(100, mood("vorkath", 1, 0));
		assertEquals(34, mood("christmas", 3, 0));
		assertEquals(33, mood("christmas", 3, 2));
		assertEquals(50, mood("flask", 2, 1), "a theme of another size has no table: evenly");
	}

	@Test
	@DisplayName("the loader plays the pool its roll picks: a boss's own art on a low roll, the theme or the holiday on a high one")
	void loaderFollowsTheRoll() {
		AsciiLoader loader = new AsciiLoader();
		try {
			loader.setKey("vorkath");
			loader.dice = () -> 0;
			loader.setRunning(true);
			assertEquals(AsciiLoader.pool("vorkath").get(0), loader.frames);
			loader.setRunning(false);
			loader.dice = () -> 99;
			loader.setRunning(true);
			String other = AsciiLoader.seasonal(LocalDate.now());
			List<List<String>> pool = AsciiLoader.pool(other);
			assertEquals(pool.get(AsciiLoader.mood(other, pool.size(), 99)), loader.frames);
			loader.setKey("no such boss");
			loader.setRunning(true);
			assertEquals(AsciiLoader.pool("flask").get(2), loader.frames, "no art, roll 99: the theme's voyage, holiday or not");
		} finally {
			loader.setRunning(false);
		}
	}
}
