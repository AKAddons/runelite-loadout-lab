package com.ll.render;

import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JLabel;
import javax.swing.JPanel;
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
 * Field report 2026-12-22: an owned twisted bow was never the pick and the
 * card gave no reason. When the style node names a bow left out for lack of
 * ammunition, the Yours card says so in one line - on a card with a set and
 * on the empty one - and the BiS card never does.
 */
class NoAmmoNoteCardTest {
	private static final String FIXTURE = "Zulrah (Serpentine) - lvl 725";
	private static final String NOTE = "Twisted bow left out: no ammunition seen";

	@SuppressWarnings("unchecked")
	private static Map<String, Object> page(String noAmmo, boolean empty, boolean bis) throws Exception {
		Map<String, Object> page = Pages.scenarios().get(FIXTURE);
		assertNotNull(page, "fixture missing: " + FIXTURE);
		int seen = 0;
		for (Map<String, Object> entry : (List<Map<String, Object>>) page.get("entries")) {
			// The fixture carries no params: the tab and the side are set here.
			Map<String, Object> params = (Map<String, Object>) entry.computeIfAbsent("params", key -> new HashMap<String, Object>());
			params.put("selectedTab", "ranged");
			params.put("viewingBis", bis);
			for (Map<String, Object> mob : (List<Map<String, Object>>) entry.get("mobs")) {
				Map<String, Object> ranged = (Map<String, Object>) ((Map<String, Object>) mob.get("styles")).get("ranged");
				assertNotNull(ranged, "test premise: the fixture has a ranged card");
				ranged.put("noAmmo", noAmmo);
				if (empty) {
					ranged.put("yours", null);
				}
				seen++;
			}
		}
		assertTrue(seen > 0, "test premise: the page holds a mob");
		return page;
	}

	private static JPanel render(Map<String, Object> page) {
		ItemManager items = mock(ItemManager.class);
		AsyncBufferedImage image = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
		when(items.getImage(anyInt())).thenReturn(image);
		when(items.getImage(anyInt(), anyInt(), anyBoolean())).thenReturn(image);
		return new ResultCards(items, mock(SpriteManager.class, org.mockito.Mockito.RETURNS_DEEP_STUBS),
			(name, args) -> { }, mock(ItemPicker.class)).render(page);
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
	@DisplayName("a card with a set names the bow left out, and its hover says where ammunition is read from")
	void theNoteRidesACardWithASet() throws Exception {
		JLabel note = labelled(render(page("Twisted bow", false, false)), NOTE);
		assertNotNull(note, "the card must say why the bow is missing");
		assertNotNull(note.getToolTipText());
		assertTrue(note.getToolTipText().contains("quiver"), "the hover names the places read: " + note.getToolTipText());
	}

	@Test
	@DisplayName("the empty card names it too, beside 'No usable ranged set'")
	void theNoteRidesTheEmptyCard() throws Exception {
		JPanel card = render(page("Twisted bow", true, false));
		assertNotNull(labelled(card, "No usable ranged set"), "test premise: the card is the empty one");
		assertNotNull(labelled(card, NOTE));
	}

	@Test
	@DisplayName("no bow named: no note")
	void noBowNoNote() throws Exception {
		assertNull(labelled(render(page(null, false, false)), "left out"));
	}

	@Test
	@DisplayName("the BiS card never carries the note: it is about what the player owns")
	void bisCarriesNoNote() throws Exception {
		assertNull(labelled(render(page("Twisted bow", false, true)), "left out"));
	}
}
