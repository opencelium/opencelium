package io.opencelium.execution.engine.intake;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.execution.engine.shared.NodePath;
import io.opencelium.execution.node.NodeError;

final class PartErrors {

	/**
	 * All errors of a run must have space in 1 document of the database, and a few long names can be in the paths and
	 * the messages of many errors.
	 */
	private static final int MAX_PATH_CHARACTERS = 5_000;

	private static final String ERROR_WITH_A_LONG_PATH = "The path of the incorrect part has more than "
			+ MAX_PATH_CHARACTERS + " characters, so this error names only the node. Use shorter names in the node, and"
			+ " start the workflow again to see the part.";

	private PartErrors() {
	}

	static ReportedError of(NodeError error) {
		return of(error.alias(), error.path(), error.code().text(), error.position(), error.line(), error.error(),
				error.reason() == null ? null : error.reason().text(), error.message(), error.element());
	}

	static ReportedError of(String alias, String path, MistakeCode code, Integer position) {
		return of(alias, path, code.text(), position, null, null, null, code.message(), null);
	}

	static ReportedError ofCode(String alias, String path, MistakeCode code, Integer line) {
		return of(alias, path, code.text(), null, line, null, null, code.message(), null);
	}

	private static ReportedError of(String alias, String path, String code, Integer position, Integer line, String error,
			String reason, String message, @Nullable Integer element) {
		return path.length() > MAX_PATH_CHARACTERS
				? new ReportedError(alias, NodePath.of(alias), code, null, null, null, reason, null, null, null,
						ERROR_WITH_A_LONG_PATH, List.of(), null, element)
				: new ReportedError(alias, path, code, position, line, error, reason, null, null, null, message,
						List.of(), null, element);
	}

}
