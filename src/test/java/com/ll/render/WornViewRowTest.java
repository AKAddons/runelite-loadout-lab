package com.ll.render;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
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
 * Andrew 2026-12-09, on the Worn view in the client: the three view buttons
 * are "cutting off the % of BiS - maybe we make that its own line below".
 * Worn, Yours and BiS fill the row; the percent beside them was clipped.
 */
class WornViewRowTest {
	private static final java.io.File SHOTS = new java.io.File("build/render-shots");

	@SuppressWarnings("unchecked")
	private static Map<String, Object> page(boolean worn) throws Exception {
		try (java.io.InputStream in = WornViewRowTest.class.getResourceAsStream("pages.txt")) {
			List<String> lines = new java.io.BufferedReader(new java.io.InputStreamReader(
				in, java.nio.charset.StandardCharsets.UTF_8)).lines()
				.collect(java.util.stream.Collectors.toList());
			for (String line : lines) {
				if (!line.isBlank() && !line.startsWith("#####")) {
					Map<String, Object> page = Pages.revive(new com.google.gson.Gson().fromJson(line, Map.class));
					if (worn) {
						mark(page);
					}
					return page;
				}
			}
		}
		throw new AssertionError("no page in the fixture");
	}

	/** Every style node (the map holding both sides) says gear is worn. */
	@SuppressWarnings("unchecked")
	private static void mark(Object node) {
		if (node instanceof Map) {
			Map<String, Object> map = (Map<String, Object>) node;
			if (map.containsKey("yours") && map.containsKey("bis")) {
				map.put("worn", true);
			}
			new ArrayList<>(map.values()).forEach(WornViewRowTest::mark);
		} else if (node instanceof List) {
			((List<Object>) node).forEach(WornViewRowTest::mark);
		}
	}

	private static JPanel card(Map<String, Object> page, int width, String shot) throws Exception {
		ItemManager items = mock(ItemManager.class);
		AsyncBufferedImage image = new AsyncBufferedImage(null, 36, 32, BufferedImage.TYPE_INT_ARGB);
		when(items.getImage(anyInt())).thenReturn(image);
		when(items.getImage(anyInt(), anyInt(), anyBoolean())).thenReturn(image);
		JPanel card = new ResultCards(items, mock(SpriteManager.class, org.mockito.Mockito.RETURNS_DEEP_STUBS),
			mock(CommandSink.class), mock(ItemPicker.class)).render(page);
		card.setSize(width, Math.min(card.getPreferredSize().height, 3000));
		layoutDeep(card);
		BufferedImage out = new BufferedImage(width, card.getHeight(), BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = out.createGraphics();
		card.paint(g);
		g.dispose();
		SHOTS.mkdirs();
		javax.imageio.ImageIO.write(out, "png", new java.io.File(SHOTS, shot + "-" + width + ".png"));
		return card;
	}

	private static void layoutDeep(Container container) {
		container.doLayout();
		for (Component child : container.getComponents()) {
			if (child instanceof Container) {
				layoutDeep((Container) child);
			}
		}
	}

	private static JLabel label(Container root, java.util.function.Predicate<String> text) {
		for (Component child : root.getComponents()) {
			if (child instanceof JLabel && ((JLabel) child).getText() != null && text.test(((JLabel) child).getText())) {
				return (JLabel) child;
			}
			if (child instanceof Container) {
				JLabel found = label((Container) child, text);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}

	/** The label's box in the card's coordinates, clipped by every parent on the way up. */
	private static java.awt.Rectangle visible(JLabel label, JPanel card) {
		java.awt.Rectangle box = new java.awt.Rectangle(0, 0, label.getWidth(), label.getHeight());
		for (Component at = label; at != card; at = at.getParent()) {
			box = SwingUtilities.convertRectangle(at, box, at.getParent())
				.intersection(new java.awt.Rectangle(0, 0, at.getParent().getWidth(), at.getParent().getHeight()));
		}
		return box;
	}

	@Test
	@DisplayName("with a Worn button the percent of BiS is a line of its own under the three views, whole at every width")
	void percentHasItsOwnLine() throws Exception {
		for (int width : new int[]{240, 225, 212, 200}) {
			JPanel card = card(page(true), width, "worn-row");
			JLabel gap = label(card, text -> text.contains("of BiS"));
			JLabel bis = label(card, "BiS"::equals);
			assertNotNull(label(card, "Worn"::equals), "the Worn button");
			assertNotNull(gap, "the percent of BiS");
			assertFalse(gap.getText().startsWith("<html>"), "one plain line, not stacked: " + gap.getText());
			Point gapAt = SwingUtilities.convertPoint(gap, 0, 0, card);
			Point bisAt = SwingUtilities.convertPoint(bis, 0, 0, card);
			assertTrue(gapAt.y >= bisAt.y + bis.getHeight(), "under the buttons at " + width + ": " + gapAt.y);
			java.awt.Rectangle seen = visible(gap, card);
			assertEquals(gap.getPreferredSize().width, seen.width, "nothing cut off the sides at " + width);
			assertEquals(gap.getPreferredSize().height, seen.height, "nothing cut off top or bottom at " + width);
			for (String side : new String[]{"Worn", "Yours", "BiS"}) {
				JLabel button = label(card, side::equals);
				assertEquals(button.getPreferredSize().width, visible(button, card).width, side + " whole at " + width);
			}
		}
	}

	@Test
	@DisplayName("with no Worn button the percent stays beside Yours and BiS")
	void twoViewsKeepOneLine() throws Exception {
		JPanel card = card(page(false), 225, "two-views-row");
		JLabel gap = label(card, text -> text.contains("of BiS"));
		JLabel bis = label(card, "BiS"::equals);
		assertNull(label(card, "Worn"::equals));
		assertNotNull(gap);
		assertSame(bis.getParent().getParent(), gap.getParent(), "the percent sits in the views' row");
	}
}
