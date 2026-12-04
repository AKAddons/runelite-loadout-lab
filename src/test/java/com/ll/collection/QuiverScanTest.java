package com.ll.collection;

import com.google.gson.Gson;
import com.ll.testsupport.InMemoryConfigManager;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Field report 2026-12-03 (Maggot King): the card said Ascension
 * crossbows, the player equipped the set - bolts into Dizana's quiver, a
 * blessing in the ammo slot, as the card shows it - and the crossbows
 * were gone from the ranged card, which fell to Karil's crossbow. The
 * quiver is two varps, not a container, so its bolts had left the ledger,
 * and the crossbows fire nothing else. */
class QuiverScanTest {
	private static final int ASCENSION_BOLTS = 34684;

	@Test
	@DisplayName("a filled quiver is one stack: the ammunition's item id and its count")
	void filledQuiverIsOneStack() {
		assertEquals(Map.of(ASCENSION_BOLTS, 2500), QuiverScan.items(ASCENSION_BOLTS, 2500));
	}

	@Test
	@DisplayName("an empty quiver - no item id (0 or -1) or a zero count - adds nothing")
	void emptyQuiverAddsNothing() {
		assertTrue(QuiverScan.items(0, 0).isEmpty());
		assertTrue(QuiverScan.items(-1, 0).isEmpty());
		assertTrue(QuiverScan.items(ASCENSION_BOLTS, 0).isEmpty());
		assertTrue(QuiverScan.items(-1, 500).isEmpty());
	}

	@Test
	@DisplayName("bolts held only in the quiver are owned, and stop being owned when the quiver empties")
	void quiverBoltsAreOwned() {
		CollectionLedger ledger = new CollectionLedger(InMemoryConfigManager.create(), new Gson());
		ledger.loadScope("std");
		ledger.update(CollectionLedger.Source.EQUIPMENT, Map.of(34681, 1));
		assertNull(ledger.owned().get(ASCENSION_BOLTS), "no bolts anywhere yet");

		assertTrue(ledger.update(CollectionLedger.Source.QUIVER, QuiverScan.items(ASCENSION_BOLTS, 2500)));
		assertEquals(2500, ledger.owned().get(ASCENSION_BOLTS));

		assertTrue(ledger.update(CollectionLedger.Source.QUIVER, QuiverScan.items(-1, 0)));
		assertNull(ledger.owned().get(ASCENSION_BOLTS));
	}

	@Test
	@DisplayName("the quiver's stack survives a restart: it is saved with the other sources")
	void quiverPersists() {
		var config = InMemoryConfigManager.create();
		CollectionLedger ledger = new CollectionLedger(config, new Gson());
		ledger.loadScope("std");
		ledger.update(CollectionLedger.Source.QUIVER, QuiverScan.items(ASCENSION_BOLTS, 2500));

		CollectionLedger again = new CollectionLedger(config, new Gson());
		again.loadScope("std");
		assertEquals(2500, again.owned().get(ASCENSION_BOLTS));
	}
}
