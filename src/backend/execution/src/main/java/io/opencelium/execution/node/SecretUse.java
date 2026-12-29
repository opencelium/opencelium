package io.opencelium.execution.node;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

sealed interface SecretUse {

	record None() implements SecretUse {

	}

	record InAHeader(Map<String, Set<String>> addresses) implements SecretUse {

		public InAHeader {
			// Not Map.copyOf: it becomes slow when many names have the same hash code.
			addresses = Collections.unmodifiableMap(new HashMap<>(addresses));
		}

		/** Only the number, because a name is a part of a text of the node. */
		@Override
		public String toString() {
			return "InAHeader[variables=" + addresses.size() + "]";
		}

	}

	record AtAnotherPlace(Integer position) implements SecretUse {

	}

}
