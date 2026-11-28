package com.ll.model;

import com.ll.data.DataService;
import com.ll.data.Tables;
import com.ll.data.Mob;
import com.ll.data.Trip;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Boss teleports (ISS-01M5RMNK62507Q42KKCJ9A7AEE, Kendyy and Andrew on
 * Discord 2026-10-24: "specific teleport items like the giantsoul amulet for
 * royal titans/obor/bryophta. zulrah has the specific zulrah teleport (or
 * master scroll book)"; Andrew's answers: "in the inventory for a boss", the
 * best one you own, a curated wiki-checked list).
 */
class BossTeleportTest {
	private static final String CATEGORY = "bossTeleport";
	private static final int ZUL_ANDRA = 12938;
	private static final int GIANTSOUL = 30638;
	private static final int RING_OF_SHADOWS = 28327;
	private static final int ARDEAGLAIS = 34033;
	private static final int PASSAGE_5 = 21146;
	private static final int DRAKANS_MEDALLION = 22400;
	private static final int SKILLS_NECKLACE_6 = 11968;
	private static final int SEED_OF_GROWTH = 34813;   // gameval ItemID.ANL_SEED_OF_GROWTH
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

	/** The boss-teleport supply nodes of one trip: a mob by name, or a curated group. */
	private static List<Map<?, ?>> teleports(String query, boolean group, IntPredicate owns,
		Map<String, String> defaults, IntPredicate unlocked) {
		PageState state = new PageState();
		CaptureLink link = new CaptureLink();
		Engine engine = new Engine(data, state, (m, p, onDone) -> {
		}, link);
		engine.setStoreOps(new TestStoreOps());
		engine.setOwnedCheck(owns);
		engine.setSupplyDefaults(() -> defaults);
		engine.setUnl(unlocked);
		if (group) {
			engine.execute("select", Map.of("query", query));
			List<Mob> mobs = state.rmobs();
			List<Map<com.ll.engine.Style, com.ll.optimizer.Service.Pick>> empty =
				new ArrayList<>();
			for (int i = 0; i < mobs.size(); i++) {
				empty.add(Map.of());
			}
			engine.onRosterResults(mobs, empty);
		} else {
			Mob mob = data.searchMonsters(query, 1).get(0);
			engine.execute("select", Map.of("id", mob.getId()));
			engine.onResults(mob, Map.of());
		}
		try {
			javax.swing.SwingUtilities.invokeAndWait(() -> {
			});
		} catch (Exception ex) {
			throw new AssertionError(ex);
		}
		Map<?, ?> entry = (Map<?, ?>) ((List<?>) link.published.get("entries")).get(0);
		List<Map<?, ?>> out = new ArrayList<>();
		for (Object node : (List<?>) entry.get("supplies")) {
			if (CATEGORY.equals(((Map<?, ?>) node).get("category"))) {
				out.add((Map<?, ?>) node);
			}
		}
		return out;
	}

	private static List<Map<?, ?>> teleports(String mob, IntPredicate owns) {
		return teleports(mob, false, owns, Map.of(CATEGORY, "DETECT_BEST"), v -> false);
	}

	private static int itemId(Map<?, ?> node) {
		return ((Number) node.get("itemId")).intValue();
	}

	@Test
	@DisplayName("Zulrah with a Zul-andra teleport owned packs it - an inventory supply, not the utility strip")
	void zulrahPacksItsScroll() {
		List<Map<?, ?>> nodes = teleports("zulrah", id -> id == ZUL_ANDRA);
		assertEquals(1, nodes.size());
		assertEquals(ZUL_ANDRA, itemId(nodes.get(0)));
		assertEquals("Boss teleport", Trip.label(CATEGORY));
		assertTrue(Trip.options(CATEGORY).stream().noneMatch(o -> o.utility), "carried in the inventory");
	}

	@Test
	@DisplayName("the Royal Titans pair packs one giantsoul amulet")
	void royalTitansPackOneAmulet() {
		List<Map<?, ?>> nodes = teleports("Royal Titans", true, id -> id == GIANTSOUL,
			Map.of(CATEGORY, "DETECT_BEST"), v -> false);
		assertEquals(1, nodes.size(), "one amulet for the pair");
		assertEquals(GIANTSOUL, itemId(nodes.get(0)));
	}

	@Test
	@DisplayName("Hespori packs the skills necklace, else a seed of growth (A New Leaf, 2026-11-18); its menu lists both, the reusable necklace first")
	void hesporiTeleports() {
		assertEquals(SKILLS_NECKLACE_6, itemId(teleports("hespori", id -> id == SKILLS_NECKLACE_6 || id == SEED_OF_GROWTH).get(0)));
		assertEquals(SEED_OF_GROWTH, itemId(teleports("hespori", id -> id == SEED_OF_GROWTH).get(0)));
		List<?> options = (List<?>) teleports("hespori", id -> id == SEED_OF_GROWTH).get(0).get("options");
		assertEquals(List.of("SKILLS_NECKLACE", "SEED_OF_GROWTH"),
			options.stream().map(o -> ((Map<?, ?>) o).get("key")).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("a mob no teleport serves gets no boss teleport, owning everything")
	void nonBossGetsNone() {
		assertTrue(teleports("abyssal demon", id -> true).isEmpty());
	}

	@Test
	@DisplayName("Zulrah's menu offers only the teleports that serve Zulrah")
	void menuListsTheBossOptionsOnly() {
		List<?> options = (List<?>) teleports("zulrah", id -> id == ZUL_ANDRA).get(0).get("options");
		assertEquals(List.of("ZUL_ANDRA_TELEPORT"),
			options.stream().map(o -> ((Map<?, ?>) o).get("key")).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("the Mad Angel packs the Ardeaglais teleport, else the necklace of passage; its menu lists both, scroll first")
	void madAngelTeleports() {
		assertEquals(ARDEAGLAIS, itemId(teleports("mad angel", id -> id == ARDEAGLAIS || id == PASSAGE_5).get(0)));
		assertEquals(PASSAGE_5, itemId(teleports("mad angel", id -> id == PASSAGE_5).get(0)));
		List<?> options = (List<?>) teleports("mad angel", id -> id == PASSAGE_5).get(0).get("options");
		assertEquals(List.of("ARDEAGLAIS_TELEPORT", "NECKLACE_OF_PASSAGE"),
			options.stream().map(o -> ((Map<?, ?>) o).get("key")).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("a stored giantsoul choice falls back to the best Zulrah teleport you own")
	void choiceForAnotherBossFallsBack() {
		List<Map<?, ?>> nodes = teleports("zulrah", false, id -> id == ZUL_ANDRA || id == GIANTSOUL,
			Map.of(CATEGORY, "GIANTSOUL_AMULET"), v -> false);
		assertEquals(ZUL_ANDRA, itemId(nodes.get(0)));
	}

	@Test
	@DisplayName("Duke Sucellus gets the ring of shadows only once its Ghorrock teleport is unlocked")
	void ringNeedsItsTablet() {
		assertTrue(teleports("duke sucellus", false, id -> id == RING_OF_SHADOWS,
			Map.of(CATEGORY, "DETECT_BEST"), v -> false).isEmpty(), "ring owned, Ghorrock still locked");
		List<Map<?, ?>> nodes = teleports("duke sucellus", false, id -> id == RING_OF_SHADOWS,
			Map.of(CATEGORY, "DETECT_BEST"), v -> v == 15142);
		assertEquals(RING_OF_SHADOWS, itemId(nodes.get(0)));
	}

	@Test
	@DisplayName("the Phantom Muspah gets the ring of shadows too - its lair opens off Ghorrock Dungeon - once the Ghorrock teleport is unlocked")
	void muspahRidesTheGhorrockTeleport() {
		// Andrew 2026-11-01: "as a teleport item for muspah you should suggest ring of shadows".
		assertTrue(teleports("phantom muspah", false, id -> id == RING_OF_SHADOWS,
			Map.of(CATEGORY, "DETECT_BEST"), v -> false).isEmpty(), "ring owned, Ghorrock still locked");
		List<Map<?, ?>> nodes = teleports("phantom muspah", false, id -> id == RING_OF_SHADOWS,
			Map.of(CATEGORY, "DETECT_BEST"), v -> v == 15142);
		assertEquals(1, nodes.size(), "one boss teleport line");
		assertEquals(RING_OF_SHADOWS, itemId(nodes.get(0)));
	}

	@Test
	@DisplayName("vyres and venators get Drakan's medallion - Ver Sinhaza and Darkmeyer for the Vyrewatch, the Castle Drakan portal for Vampyrium once its shrine is prayed at")
	void vyresAndVenatorsRideDrakansMedallion() {
		// Andrew 2026-11-02: "vyres/venators should have drakan teleport included".
		List<Map<?, ?>> sentinel = teleports("vyrewatch sentinel", id -> id == DRAKANS_MEDALLION);
		assertEquals(1, sentinel.size(), "the sentinels: one boss teleport line (Darkmeyer)");
		assertEquals(DRAKANS_MEDALLION, itemId(sentinel.get(0)));
		assertEquals(1, teleports("vyrewatch", id -> id == DRAKANS_MEDALLION).size(), "the Meiyerditch vyrewatch too (Ver Sinhaza)");
		assertTrue(teleports("venator", false, id -> id == DRAKANS_MEDALLION,
			Map.of(CATEGORY, "DETECT_BEST"), v -> false).isEmpty(), "medallion owned, the castle shrine not yet prayed at");
		for (String mob : List.of("venator", "ancient feral vyre", "blood-starved venator")) {
			List<Map<?, ?>> nodes = teleports(mob, false, id -> id == DRAKANS_MEDALLION,
				Map.of(CATEGORY, "DETECT_BEST"), v -> v == 15470);
			assertEquals(1, nodes.size(), mob + ": one boss teleport line (Castle Drakan)");
			assertEquals(DRAKANS_MEDALLION, itemId(nodes.get(0)));
		}
	}

	@Test
	@DisplayName("scrolls stored in the master scroll book read as owned - Zul-andra, Key master and Ardeaglais; the ring's set unlocks read back")
	void scrollBookCountsAsOwned() {
		assertEquals(Set.of(ZUL_ANDRA, 13249, ARDEAGLAIS), com.ll.collection.PotionStorage.owned(
			v -> v == 5683 ? 3 : v == 5684 ? 1 : v == 15749 ? 2 : 0).keySet());
		assertTrue(com.ll.collection.PotionStorage.tracks(5683), "a scroll stored or used re-reads ownership");
		assertEquals(Map.of(), com.ll.collection.PotionStorage.owned(v -> 0));
		assertEquals(Set.of(15142), Trip.unlocked(v -> v == 15142 ? 1 : 0));
	}

	@Test
	@DisplayName("every boss a teleport names exists in the monster corpus")
	void everyBossExists() {
		Set<String> names = data.getMonsters().stream().map(m -> m.getName().toLowerCase()).collect(Collectors.toSet());
		for (Trip.Option option : Trip.options(CATEGORY)) {
			assertTrue(option.monsters.length > 0, option.key + " names its bosses");
			for (String boss : option.monsters) {
				assertTrue(names.contains(boss), option.key + " names " + boss + ", which the corpus lacks");
			}
		}
	}
}
