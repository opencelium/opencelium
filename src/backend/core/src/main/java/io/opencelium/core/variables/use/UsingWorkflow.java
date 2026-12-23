package io.opencelium.core.variables.use;

import org.springframework.modulith.NamedInterface;

/**
 * 1 workflow that uses a global variable, for an OpenCelium user who can read the workflow.
 *
 * @param key  the workflow key
 * @param name the workflow name
 */
@NamedInterface(name = "in-use", propagate = false)
public record UsingWorkflow(String key, String name) {

	/** Without the key and the name: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "UsingWorkflow[]";
	}

}
