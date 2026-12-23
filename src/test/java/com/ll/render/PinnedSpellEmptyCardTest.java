package com.ll.render;

import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.util.AsyncBufferedImage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Field report 2026-12-16: a player picked the wrong spell by hand, the
 * magic card answered "No usable magic set", and the spell row - the only
 * control that changes or clears the pick - lived on the result it had just
 * removed. The row now stays on the empty card.
 */
class PinnedSpellEmptyCardTest {
	private static final String FIXTURE = "Vorkath - lvl 732 | thralls on, magic tab";

	/** The magic-tab page with the player's side of the magic card gone. */
	@SuppressWarnings("unchecked")
	private static Map<String, Object> page(String pinnedSpell, boolean empty) throws Exception {
		Map<String, Object> page = Pages.scenarios().get(FIXTURE);
		assertNotNull(page, "fixture missing: " + FIXTURE);
		List<Map<String, Object>> mobs = new ArrayList<>();
		mobs(page, mobs);
		assertFalse(mobs.isEmpty(), "test premise: the page holds a mob");
		for (Map<String, Object> mob : mobs) {
			mob.put("pinnedSpell", pinnedSpell);
			if (empty) {
				((Map<String, Object>) ((Map<String, Object>) mob.get("styles")).get("magic")).put("yours", null);
			}
		}
		return page;
	}

	@SuppressWarnings("unchecked")
	private static void mobs(Object node, List<Map<String, Object>> out) {
		if (node instanceof Map) {
			Map<String, Object> map = (Map<String, Object>) node;
			if (map.get("styles") instanceof Map && ((Map<String, Object>) map.get("styles")).get("magic") != null) {
				out.add(map);
			}
			new ArrayList<>(map.values()).forEach(value -> mobs(value, out));
		} else if (node instanceof List) {
			((List<Object>) node).forEach(value -> mobs(value, out));
		}
	}

	private static ResultCards cards(List<String> sent) {
		ItemManager items = mock(ItemManager.class);
		AsyncBufferedImage image = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
		when(items.getImage(anyInt())).thenReturn(image);
		when(items.getImage(anyInt(), anyInt(), anyBoolean())).thenReturn(image);
		return new ResultCards(items, mock(SpriteManager.class, org.mockito.Mockito.RETURNS_DEEP_STUBS),
			(name, args) -> sent.add(name + ":" + args.get("name")), mock(ItemPicker.class));
	}

	private static void labels(Component node, List<JLabel> out) {
		if (node instanceof JLabel) {
			out.add((JLabel) node);
		}
		if (node instanceof Container) {
			for (Component child : ((Container) node).getComponents()) {
				labels(child, out);
			}
		}
	}

	private static JLabel labelled(JPanel card, String text) {
		List<JLabel> all = new ArrayList<>();
		labels(card, all);
		for (JLabel label : all) {
			if (label.getText() != null && label.getText().contains(text)) {
				return label;
			}
		}
		return null;
	}

	@Test
	@DisplayName("test premise: a card with a result shows the pinned spell as a clickable row")
	void theRowRidesACardWithAResult() throws Exception {
		JPanel card = cards(new ArrayList<>()).render(page("Fire Surge", false));
		JLabel row = labelled(card, "Fire Surge (pinned)");
		assertNotNull(row);
		assertTrue(row.getMouseListeners().length > 0);
	}

	@Test
	@DisplayName("a pinned spell with no usable set still shows its row, so the pick can be changed")
	void theRowStaysOnTheEmptyCard() throws Exception {
		JPanel card = cards(new ArrayList<>()).render(page("Crumble Undead", true));
		assertNotNull(labelled(card, "No usable magic set"), "test premise: the card is the empty one");
		JLabel row = labelled(card, "Crumble Undead (pinned)");
		assertNotNull(row, "the empty card must name the pinned spell");
		assertTrue(row.getMouseListeners().length > 0, "and the name must open the spell picker");
	}

	@Test
	@DisplayName("the empty card with no pinned spell offers the picker too")
	void theRowStaysWithoutAPin() throws Exception {
		JPanel card = cards(new ArrayList<>()).render(page("", true));
		JLabel row = labelled(card, "Auto spell");
		assertNotNull(row);
		assertTrue(row.getMouseListeners().length > 0);
	}

	@Test
	@DisplayName("the picker's first entry clears the pin: Auto spell sends an empty name")
	void autoSpellClearsThePin() throws Exception {
		List<String> sent = new ArrayList<>();
		ResultCards cards = cards(sent);
		cards.render(page("Crumble Undead", true));
		JPopupMenu menu = cards.spellMenu("Crumble Undead");
		JCheckBoxMenuItem auto = (JCheckBoxMenuItem) menu.getComponent(0);
		assertEquals("Auto spell (best castable)", auto.getText());
		assertFalse(auto.isSelected(), "a pinned spell is not Auto");
		auto.doClick();
		assertEquals(List.of("set-pinned-spell:"), sent);
		assertTrue(((JCheckBoxMenuItem) cards.spellMenu("").getComponent(0)).isSelected(), "no pin: Auto is the pick");
	}
}
