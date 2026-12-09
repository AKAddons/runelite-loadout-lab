package com.ll.render;

import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JPopupMenu;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Andrew 2026-12-09: "i can set my offensive prayer to none but i can't set
 * my defensive prayer to none" - asked for "in the defensive prayer in the
 * card by the kill time and accuracy". The damage-taken line is the picker:
 * Detect best / None, as the offensive prayer's menu opens.
 */
class ProtectionPickMenuTest {
	private static ResultCards cards(List<String> sent, boolean off) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("noProtect", off);
		params.put("prayerPicks", new LinkedHashMap<>());
		params.put("boostPicks", new LinkedHashMap<>());
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("params", params);
		Map<String, Object> page = new LinkedHashMap<>();
		page.put("entries", List.of(entry));
		ResultCards cards = new ResultCards(
			mock(ItemManager.class, org.mockito.Mockito.RETURNS_DEEP_STUBS),
			mock(SpriteManager.class, org.mockito.Mockito.RETURNS_DEEP_STUBS),
			(name, args) -> sent.add(name + ":" + args.get("param") + ":" + args.get("value")),
			mock(ItemPicker.class));
		cards.render(page);
		return cards;
	}

	private static List<JCheckBoxMenuItem> checks(JPopupMenu menu) {
		List<JCheckBoxMenuItem> out = new ArrayList<>();
		for (Component c : menu.getComponents()) {
			out.add((JCheckBoxMenuItem) c);
		}
		return out;
	}

	@Test
	@DisplayName("the menu is Detect best and None; Detect is ticked until None is picked, and each click sends the pick")
	void menu() {
		List<String> sent = new ArrayList<>();
		List<JCheckBoxMenuItem> auto = checks(cards(sent, false).protectMenu());
		assertEquals(List.of("Detect best", "None (no protection prayer)"),
			List.of(auto.get(0).getText(), auto.get(1).getText()));
		assertTrue(auto.get(0).isSelected());
		assertFalse(auto.get(1).isSelected());
		auto.get(1).doClick();
		assertEquals(List.of("set-param:noProtect:true"), sent);

		sent.clear();
		List<JCheckBoxMenuItem> none = checks(cards(sent, true).protectMenu());
		assertFalse(none.get(0).isSelected());
		assertTrue(none.get(1).isSelected(), "the pick is ticked");
		none.get(0).doClick();
		assertEquals(List.of("set-param:noProtect:false"), sent, "Detect puts the prayer back");
	}

	@Test
	@DisplayName("with None picked the tooltip says which prayer is off, not that the Prayer level is short")
	void tooltipSaysItIsAPick() {
		Map<String, Object> node = new LinkedHashMap<>();
		node.put("coverage", "full");
		node.put("dps", 6.0);
		node.put("unprayedDps", 6.0);
		node.put("protectPrayer", null);
		node.put("prayerLow", "Protect from Melee");
		assertTrue(ResultCards.dtpsLine(node)[1].startsWith("Protect from Melee is above your Prayer level"));
		node.put("protectOff", true);
		String tip = ResultCards.dtpsLine(node)[1];
		assertTrue(tip.startsWith("Protect from Melee is off (your pick) - takes ~6.0 dps"), tip);
		node.put("prayerLow", null);
		assertTrue(ResultCards.dtpsLine(node)[1].startsWith("No protection prayer helps"),
			"nothing to turn off: " + ResultCards.dtpsLine(node)[1]);
	}
}
