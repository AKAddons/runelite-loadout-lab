package com.ll.model;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Field report 2026-08-31 (Not on Hand): "If i click and remove the prayer
 * shown, when I try to add it back there is no longer an option to do so."
 *
 * <p>The assume icons ARE the pickers. An empty assume label used to return
 * a null node, which erased both icons - picking None removed the only
 * control that could undo it. The empty state is now a real node with
 * sentinel values (-1), which the render side draws as the prayer-book
 * wings and the muted dash, both still clickable.
 */
class AssumeSentinelTest {
	@Test
	@DisplayName("an empty assume label yields sentinel pickers, never null")
	void emptyLabelKeepsThePickers() {
		for (String label : new String[]{null, ""}) {
			Map<String, Object> node = RenderModel.assumeNode(label);
			assertNotNull(node, "a null node erases the pickers (label=" + label + ")");
			assertEquals(-1, node.get("prayerSprite"), "sentinel prayer sprite");
			assertEquals(-1, node.get("boostItem"), "sentinel boost item");
			assertEquals("No prayer or boost", node.get("text"));
		}
	}

	@Test
	@DisplayName("real labels still resolve their icons")
	void realLabelsUnchanged() {
		Map<String, Object> node = RenderModel.assumeNode("Piety + Super combat");
		assertNotNull(node);
		assertTrue((int) node.get("prayerSprite") > 0, "Piety resolves a sprite");
		assertTrue((int) node.get("boostItem") > 0, "Super combat resolves an item");
	}

	/** GitHub issue 19 (2026-11-29): "changing the suggested prayer to 'None
	 * prayerless' ... will also hide the potion from the view and the gear
	 * loadout in the bank filter. The dps calculation do still seem to factor
	 * in the potion". With no prayer the label is the boost alone, and the
	 * node read it as the prayer. */
	@Test
	@DisplayName("a prayerless pick keeps its boost: the potion still has its item, and no prayer is drawn")
	void prayerlessKeepsTheBoost() {
		Map<String, Object> node = RenderModel.assumeNode("Super combat");
		assertEquals(RenderModel.assumeNode("Piety + Super combat").get("boostItem"), node.get("boostItem"));
		assertTrue((int) node.get("boostItem") > 0);
		assertEquals(-1, node.get("prayerSprite"), "no prayer: the picker's sentinel");
		assertEquals(true, RenderModel.assumeNode("Overload (+)").get("boostSupplied"), "a raid's boost stays the raid's");
	}

	/** The same split, the other way: an account below Piety prays two
	 * prayers, and their label carries " + " itself. */
	@Test
	@DisplayName("a compound prayer keeps its boost: the potion is the label's tail, the lead prayer the icon")
	void compoundPrayerKeepsTheBoost() {
		Map<String, Object> node = RenderModel.assumeNode("Ultimate Strength + Incredible Reflexes + Super combat");
		assertEquals(RenderModel.assumeNode("Piety + Super combat").get("boostItem"), node.get("boostItem"));
		assertEquals(RenderModel.assumeNode("Ultimate Strength").get("prayerSprite"), node.get("prayerSprite"));
		assertTrue((int) node.get("prayerSprite") > 0);
		Map<String, Object> unboosted = RenderModel.assumeNode("Ultimate Strength + Incredible Reflexes");
		assertEquals(-1, unboosted.get("boostItem"), "two prayers and no boost");
		assertEquals(node.get("prayerSprite"), unboosted.get("prayerSprite"));
	}

	/** Andrew 2026-09-02: the boost potion is a supply to bring - unless
	 * the raid hands it out (CoX overloads, ToA salts). */
	@Test
	@DisplayName("a raid-supplied boost is flagged so the supplies row does not pack it")
	void raidSuppliedBoostsAreFlagged() {
		Map<String, Object> potion = RenderModel.assumeNode("Rigour + Divine ranging potion");
		assertEquals(23733, potion.get("boostItem"));
		assertEquals(false, potion.get("boostSupplied"));
		assertEquals(true, RenderModel.assumeNode("Piety + Overload (+)").get("boostSupplied"));
		assertEquals(true, RenderModel.assumeNode("Piety + Smelling salts").get("boostSupplied"));
		assertEquals(false, RenderModel.assumeNode("Augury + Saturated heart").get("boostSupplied"));
	}
}
