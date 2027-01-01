package io.opencelium.core.workflow.legacy;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;

public sealed interface OldTemplateResult {

	record Converted(WorkflowBody body, List<CheckResponse.Entry> warnings) implements OldTemplateResult {

		public Converted {
			warnings = List.copyOf(warnings);
		}

	}

	record UnknownVersion() implements OldTemplateResult {

	}

	/// `index` is `null` when the error is at no step, or when the step has no index.
	record InvalidOldTemplate(@Nullable String index) implements OldTemplateResult {

		/// Without the index, which is a text of the file: a log line can show the text of a record.
		@Override
		public String toString() {
			return "InvalidOldTemplate[]";
		}

	}

	/// A field binding fills the step `step` at `index`, which has no body in the file.
	record IncompleteOldTemplate(String index, String step) implements OldTemplateResult {

		/// Without the index and the step, which are texts of the file.
		@Override
		public String toString() {
			return "IncompleteOldTemplate[]";
		}

	}

	record TooLarge() implements OldTemplateResult {

	}

}
