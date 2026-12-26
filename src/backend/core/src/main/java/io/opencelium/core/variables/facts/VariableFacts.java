package io.opencelium.core.variables.facts;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.springframework.modulith.NamedInterface;

import io.opencelium.execution.reference.ReferencePath;

/**
 * The facts of 1 name for 1 OpenCelium user. They hold no value, no owner and no description of the global variable. A
 * workflow can name hundreds of thousands of global variables, so the facts hold only what the question asked for, and an
 * empty set needs no memory of its own.
 *
 * @param usable            {@code true} when the OpenCelium user has the access level {@code execute} or a higher one
 *                          on the global variable; {@code false} also for a name that no global variable has, so that
 *                          the 2 cases look the same
 * @param insideLimit       {@code true} when the workflow limit permits the workflow of the check: the global variable has
 *                          no workflow limit, or its workflow limit has the workflow key; always {@code false} when the
 *                          OpenCelium user cannot use the global variable
 * @param secret            {@code true} for a secret global variable, also when the OpenCelium user cannot use it
 * @param addresses         the given addresses that a request can send the secret to, each as {@code scheme://host:port};
 *                          empty for a global variable that is not secret and when the OpenCelium user cannot use it
 * @param pathsWithoutValue the given paths that find nothing in the value; empty when the OpenCelium user cannot use
 *                          the global variable
 */
@NamedInterface(name = "workflows", propagate = false)
public record VariableFacts(boolean usable, boolean insideLimit, boolean secret, Set<String> addresses,
		Set<ReferencePath> pathsWithoutValue) {

	public VariableFacts {
		// The small form is safe here: a global variable has only a few addresses, also when all have 1 hash code.
		addresses = Set.copyOf(addresses);
		// Not Set.copyOf: an HTTP client can choose many paths with 1 hash code, and only a HashSet stays fast then.
		pathsWithoutValue = pathsWithoutValue.isEmpty() ? Set.of()
				: Collections.unmodifiableSet(new HashSet<>(pathsWithoutValue));
	}

	/** The facts of a global variable without an address: one that is not secret or that the OpenCelium user cannot use. */
	public VariableFacts(boolean usable, boolean insideLimit, boolean secret, Set<ReferencePath> pathsWithoutValue) {
		this(usable, insideLimit, secret, Set.of(), pathsWithoutValue);
	}

	/** Without the addresses and the paths: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "VariableFacts[usable=" + usable + ", insideLimit=" + insideLimit + ", secret=" + secret + "]";
	}

}
