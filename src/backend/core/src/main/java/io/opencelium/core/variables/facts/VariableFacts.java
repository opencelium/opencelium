package io.opencelium.core.variables.facts;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

import io.opencelium.execution.reference.ReferencePath;

/**
 * A name that the OpenCelium user cannot use has the facts of an unknown name, but {@code secret} is still {@code true}
 * for a secret global variable: a new or changed node must not show this user that the name is a secret.
 */
@NamedInterface(name = "workflows", propagate = false)
public record VariableFacts(boolean usable, boolean insideLimit, boolean secret, Set<String> addresses,
		Set<ReferencePath> pathsWithoutValue) {

	public VariableFacts {
		// The small form is safe here: a global variable has only a few addresses, also when all have 1 hash code.
		addresses = Set.copyOf(addresses);
		// Not Set.copyOf: an HTTP client can choose many paths with 1 hash code, and only a HashSet stays fast then. An
		// empty set must need no memory of its own: a workflow can name very many global variables.
		pathsWithoutValue = pathsWithoutValue.isEmpty() ? Set.of()
				: Collections.unmodifiableSet(new HashSet<>(pathsWithoutValue));
	}

	public VariableFacts(boolean usable, boolean insideLimit, boolean secret, Set<ReferencePath> pathsWithoutValue) {
		this(usable, insideLimit, secret, Set.of(), pathsWithoutValue);
	}

	/** Without the addresses and the paths: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "VariableFacts[usable=" + usable + ", insideLimit=" + insideLimit + ", secret=" + secret + "]";
	}

}
