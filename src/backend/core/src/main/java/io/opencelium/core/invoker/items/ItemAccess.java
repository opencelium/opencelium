package io.opencelium.core.invoker.items;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "connectors", propagate = false)
public enum ItemAccess {

	PUBLIC("public"),

	PROTECTED("protected"),

	PRIVATE("private");

	private final String text;

	ItemAccess(String text) {
		this.text = text;
	}

	public String text() {
		return text;
	}

	static ItemAccess of(String text) {
		for (ItemAccess access : values()) {
			if (access.text.equals(text)) {
				return access;
			}
		}
		throw new IllegalStateException("A stored item has no access that the invoker format has.");
	}

}
