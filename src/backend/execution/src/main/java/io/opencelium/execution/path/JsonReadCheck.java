package io.opencelium.execution.path;

/**
 * Checks the memory of a JSON value while the reader makes it from its text, because the value can need many times the
 * memory of the text. The reader tells each part of the value. An exception of a method ends the read, and the caller of
 * the read gets it.
 * <p>
 * Each check gets the texts, because 1 text can be very large. The other parts are for a check that adds up the memory of
 * the value. A check that measures the memory of its thread does not need them.
 */
@FunctionalInterface
public interface JsonReadCheck {

	/** The value gets a text, which the reader makes after this call. The name of a member is no such text. */
	void text(int characters);

	/** The value gets a number, an array or an object. */
	default void value(Object value) {
		// Only for a check that adds up the memory.
	}

	/** An array gets its next element. */
	default void element(int elements) {
		// Only for a check that adds up the memory.
	}

	/** An object gets its next member, also when it has a member with the name already. */
	default void member(String name) {
		// Only for a check that adds up the memory.
	}

}
