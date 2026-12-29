package io.opencelium.execution.path;

@FunctionalInterface
public interface JsonReadCheck {

	/** Called before the reader makes the text. The name of a member comes only to {@link #member}. */
	void text(int characters);

	/** An array and an object are still empty here. */
	default void value(Object value) {
	}

	/** {@code elements} is the number of the elements before this one. */
	default void element(int elements) {
	}

	/** Also for a second member with the same name, which replaces the first one. */
	default void member(String name) {
	}

}
