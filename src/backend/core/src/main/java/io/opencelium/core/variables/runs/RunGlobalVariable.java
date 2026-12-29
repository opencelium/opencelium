package io.opencelium.core.variables.runs;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.transport.GlobalVariableData;

@NamedInterface(name = "runs", propagate = false)
public sealed interface RunGlobalVariable {

	/**
	 * {@code secret} is {@code null} for a global variable that is not secret. For a secret one, {@code data} has no
	 * ciphertext yet: the caller must encrypt the secret for it.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record Usable(GlobalVariableData data, SecretReference secret) implements RunGlobalVariable {

		/** Without the secret reference: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Usable[data=" + data + "]";
		}

	}

	@NamedInterface(name = "runs", propagate = false)
	record AboveLimit() implements RunGlobalVariable {

	}

	/**
	 * 1 result for an unknown name, for an access level below {@code execute} and for a workflow limit without the
	 * workflow, so that the error of a run does not tell them apart.
	 */
	@NamedInterface(name = "runs", propagate = false)
	record NotUsable() implements RunGlobalVariable {

	}

}
