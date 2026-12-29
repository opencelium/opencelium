package io.opencelium.execution.node;

import java.util.List;

public sealed interface LoopScriptResult permits LoopScriptResult.Items, IncorrectNode {

	record Items(List<?> list) implements LoopScriptResult {

		/// Without the list: a log line can show the text of a record.
		@Override
		public String toString() {
			return "Items[]";
		}

	}

}
