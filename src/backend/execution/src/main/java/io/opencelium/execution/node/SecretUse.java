package io.opencelium.execution.node;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * What a value of a node does with the secret global variables of the run. The preparation finds it 1 time in the text of
 * the workflow. So each later operation knows that a value gets a secret before it asks the run for this secret.
 */
sealed interface SecretUse {

	/** The value names no secret global variable. */
	record None() implements SecretUse {

	}

	/**
	 * A header of a {@code request} node names 1 or more secret global variables. The header gets its value only at the
	 * send, and only when the URL has an address of each of them.
	 *
	 * @param addresses the accepted addresses of each of these global variables by its name, each address as
	 *                  {@code scheme://host:port}
	 */
	record InAHeader(Map<String, Set<String>> addresses) implements SecretUse {

		/** Copies the names, so that the object does not change after its constructor. */
		public InAHeader {
			// Not Map.copyOf: it becomes slow when many names have the same hash code.
			addresses = Collections.unmodifiableMap(new HashMap<>(addresses));
		}

		/** Only the number: a name is a part of a text of the node, and no text form shows one. */
		@Override
		public String toString() {
			return "InAHeader[variables=" + addresses.size() + "]";
		}

	}

	/**
	 * A value at another place names 1 or more secret global variables, so the node is incorrect.
	 *
	 * @param position the index of the first character of the first of these references in the text of the expression;
	 *                 {@code null} for a value that is no expression
	 */
	record AtAnotherPlace(Integer position) implements SecretUse {

	}

}
