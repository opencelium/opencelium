package io.opencelium.core.variables.runs;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.GlobalVariableData;

/**
 * What a run of a workflow gets for 1 name of a global variable in its nodes: the data of the global variable, or the
 * reason why the run cannot use it.
 */
@NamedInterface(name = "runs", propagate = false)
public sealed interface RunGlobalVariable {

	/**
	 * The owner of the workflow can use the global variable, and its workflow limit permits the workflow.
	 *
	 * @param data   the data of the global variable for the engine, without a ciphertext: the caller must encrypt the
	 *               secret for it
	 * @param secret the secret reference of the value of a secret global variable; {@code null} for one that is not secret
	 */
	@NamedInterface(name = "runs", propagate = false)
	record Usable(GlobalVariableData data, SecretReference secret) implements RunGlobalVariable {

		/** Without the secret reference: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Usable[data=" + data + "]";
		}

	}

	/**
	 * The run has no reason against the global variable, but the data of the run is above its limit, so core does not keep
	 * the data of this one.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record AboveLimit() implements RunGlobalVariable {

	}

	/**
	 * No global variable of the current tenant has the name, the owner of the workflow has no access level {@code execute}
	 * on it, or its workflow limit does not have the workflow. The result does not tell the 3 cases apart.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record NotUsable() implements RunGlobalVariable {

	}

}
