package io.opencelium.core.invoker.items;

import org.springframework.modulith.NamedInterface;

/**
 * The access of an item of the config of an invoker. Each access has its text in the invoker format, and this enum is
 * the only place that maps the 2 forms.
 */
@NamedInterface(name = "connectors", propagate = false)
public enum ItemAccess {

	/** The connector gives a value, and each OpenCelium user with access to the connector sees it. */
	PUBLIC("public"),

	/** The connector gives a value, and the secret storage keeps it. */
	PROTECTED("protected"),

	/** The text of the item in the invoker gives the rule for its value; the connector gives none. */
	PRIVATE("private");

	private final String text;

	ItemAccess(String text) {
		this.text = text;
	}

	/** @return the text of the access in the invoker format: {@code public}, {@code protected} or {@code private} */
	public String text() {
		return text;
	}

	/**
	 * @param text the access of a stored item as the invoker format gives it
	 * @return the access with the text
	 * @throws IllegalStateException when the text is none of the 3 that the invoker format has; the message holds no
	 *                               part of the text
	 */
	static ItemAccess of(String text) {
		for (ItemAccess access : values()) {
			if (access.text.equals(text)) {
				return access;
			}
		}
		throw new IllegalStateException("A stored item has no access that the invoker format has.");
	}

}
