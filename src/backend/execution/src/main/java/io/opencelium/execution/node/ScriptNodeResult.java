package io.opencelium.execution.node;

/** The result of 1 execution of a script node: the value of its script, or its errors. */
public sealed interface ScriptNodeResult permits ScriptNodeResult.Done, IncorrectNode {

	/**
	 * The script gave a value.
	 *
	 * @param result the value as a JSON text, for the execution data
	 */
	record Done(String result) implements ScriptNodeResult {

		/** Without the value: it can be a credential, and a log line shows a record. */
		@Override
		public String toString() {
			return "Done[]";
		}

	}

}
