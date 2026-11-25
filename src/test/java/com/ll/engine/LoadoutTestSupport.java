package com.ll.engine;

import com.ll.data.Gear;

/**
 * Kit queries only the test suite asks for. Kept out of main source so
 * they do not count against the Plugin Hub bot's 200k token budget; the
 * logic is the production version verbatim, over the public
 * {@link Kit#getGear()} view.
 */
public final class LoadoutTestSupport {
	private LoadoutTestSupport() {
	}

	/** Items in this set you would risk in PvP (tradeables). */
	public static int tradeableCount(Kit kit) {
		int count = 0;
		for (Gear item : kit.getGear().values()) {
			if (item != null && item.isTradeable()) {
				count++;
			}
		}
		return count;
	}
}
