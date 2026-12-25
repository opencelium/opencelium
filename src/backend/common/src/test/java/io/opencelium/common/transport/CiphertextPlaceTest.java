package io.opencelium.common.transport;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * A ciphertext decrypts only at its own place, so 2 different places never have the same text. The person who writes an
 * invoker chooses the item names, and an item name can have each character, so it can look like a part of another place.
 * The tests need no knowledge of the form of the text: they try each part of the text of a place as a connector key and as
 * an item name.
 */
class CiphertextPlaceTest {

	private static final String CONNECTOR = "a1";

	/** The characters of a connector key: the URL-safe form of Base64. */
	private static final Pattern CONNECTOR_KEY = Pattern.compile("[A-Za-z0-9_-]+");

	@Test
	void ofProxyPasswordGivesAPlaceThatNoItemHasWhenAnItemNameLooksLikeAPartOfIt() {
		CiphertextPlace place = CiphertextPlace.ofProxyPassword(CONNECTOR);

		assertEquals(Set.of(), itemsAt(place));
	}

	@Test
	void ofItemGivesAPlaceThatNoOtherItemHasWhenTheItemNameLooksLikeAPlace() {
		Item item = new Item(CONNECTOR, CiphertextPlace.ofItem(CONNECTOR, "k").text());

		Set<Item> others = itemsAt(CiphertextPlace.ofItem(item.connector(), item.name()));
		others.remove(item);

		assertEquals(Set.of(), others);
	}

	@Test
	void ofProxyPasswordGivesAnotherPlaceWhenTheConnectorIsAnotherOne() {
		assertNotEquals(CiphertextPlace.ofProxyPassword(CONNECTOR), CiphertextPlace.ofProxyPassword("a2"));
	}

	/** Each item with this place whose connector key and item name are parts of the text of the place. */
	private static Set<Item> itemsAt(CiphertextPlace place) {
		Set<String> parts = new HashSet<>();
		for (int from = 0; from < place.text().length(); from++) {
			for (int to = from + 1; to <= place.text().length(); to++) {
				parts.add(place.text().substring(from, to));
			}
		}
		Set<Item> items = new HashSet<>();
		parts.stream().filter(CONNECTOR_KEY.asMatchPredicate()).forEach(connector -> {
			for (String name : parts) {
				if (CiphertextPlace.ofItem(connector, name).equals(place)) {
					items.add(new Item(connector, name));
				}
			}
		});
		return items;
	}

	private record Item(String connector, String name) {

	}

}
