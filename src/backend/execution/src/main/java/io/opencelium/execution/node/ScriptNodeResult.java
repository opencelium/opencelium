package io.opencelium.execution.node;

public sealed interface ScriptNodeResult permits ScriptNodeResult.Done, IncorrectNode {

	record Done(String result) implements ScriptNodeResult {

		/** Without the value, which can be a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Done[]";
		}

	}

}
