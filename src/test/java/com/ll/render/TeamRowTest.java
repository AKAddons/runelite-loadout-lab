package com.ll.render;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Team row (field report 2026-11-25; Andrew, same day: "i don't like
 * chip cycling, drop downs are better"): a drop-down of hits per weapon,
 * the godsword's damage typed, the two spells as switches.
 */
class TeamRowTest {
	private static <T> List<T> all(Container root, Class<T> type) {
		List<T> out = new ArrayList<>();
		for (Component c : root.getComponents()) {
			if (type.isInstance(c)) out.add(type.cast(c));
			if (c instanceof Container) out.addAll(all((Container) c, type));
		}
		return out;
	}

	private static List<String> labels(JPanel row) {
		List<String> out = new ArrayList<>();
		for (JLabel label : all(row, JLabel.class)) out.add(label.getText());
		return out;
	}

	@Test
	@DisplayName("off a demon: three hit drop-downs, the godsword box and the two spells")
	void plainTarget() {
		JPanel row = RenderSurface.teamEditor("", false, spec -> {
		});
		assertEquals(List.of("DWH", "Elder maul", "Ralos", "BGS dmg", "Vulnerability", "Accursed"), labels(row));
		assertEquals(3, all(row, JComboBox.class).size());
		assertEquals(1, all(row, JTextField.class).size());
	}

	@Test
	@DisplayName("against a demon the arclight and emberlight drop-downs join the row")
	void demonTarget() {
		JPanel row = RenderSurface.teamEditor("", true, spec -> {
		});
		assertTrue(labels(row).containsAll(List.of("Arclight", "Emberlight")));
		assertEquals(5, all(row, JComboBox.class).size());
	}

	@Test
	@DisplayName("the row opens on what is set, and showing it sends nothing")
	void showsTheCurrentSpec() {
		List<String> sent = new ArrayList<>();
		JPanel row = RenderSurface.teamEditor("bgs:40,dwh:2", false, sent::add);
		assertEquals(2, all(row, JComboBox.class).get(0).getSelectedItem());
		assertEquals(0, all(row, JComboBox.class).get(1).getSelectedItem());
		assertEquals("40", all(row, JTextField.class).get(0).getText());
		assertTrue(sent.isEmpty());
	}

	@Test
	@DisplayName("picking a count sends the whole spec, the other drains kept")
	void pickingSendsTheSpec() {
		List<String> sent = new ArrayList<>();
		JPanel row = RenderSurface.teamEditor("dwh:2", false, sent::add);
		all(row, JComboBox.class).get(1).setSelectedItem(1);
		assertEquals(List.of("dwh:2,elderMaul:1"), sent);
	}

	@Test
	@DisplayName("godsword damage is typed and sent on Enter; anything but a number clears it")
	void godswordDamageIsTyped() {
		List<String> sent = new ArrayList<>();
		JTextField box = all(RenderSurface.teamEditor("", false, sent::add), JTextField.class).get(0);
		box.setText("65");
		box.postActionEvent();
		box.setText("lots");
		box.postActionEvent();
		assertEquals(List.of("bgs:65", ""), sent);
	}

	@Test
	@DisplayName("setting a count back to 0 drops it from the spec")
	void zeroDropsTheDrain() {
		List<String> sent = new ArrayList<>();
		JPanel row = RenderSurface.teamEditor("dwh:2,elderMaul:1", false, sent::add);
		all(row, JComboBox.class).get(0).setSelectedItem(0);
		assertEquals(List.of("elderMaul:1"), sent);
	}
}
