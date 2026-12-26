package io.opencelium.execution.engine.intake;

import io.opencelium.common.transport.ReportedError;
import io.opencelium.execution.engine.shared.NodePath;
import io.opencelium.execution.node.NodeError;

/**
 * Makes the errors of a run at a part of a node, for the examination before the run and for the execution of the node. A
 * few long names can be around many small mistakes, and the path and the message of each error repeat these names. So an
 * error with a very long path names only its node. All errors of a run then have space in 1 document of the database,
 * together with the nodes of the largest workflow.
 */
final class PartErrors {

	/** The most characters of the path of an error. */
	private static final int MAX_PATH_CHARACTERS = 5_000;

	private static final String ERROR_WITH_A_LONG_PATH = "The path of the incorrect part has more than "
			+ MAX_PATH_CHARACTERS + " characters, so this error names only the node. Use shorter names in the node, and"
			+ " start the workflow again to see the part.";

	private PartErrors() {
	}

	/**
	 * @param error an incorrect field of a {@code request} node or of an {@code operation} node, an incorrect condition, or
	 *              an input with an incorrect value of the run or a script without a value of a script node
	 */
	static ReportedError of(NodeError error) {
		return of(error.alias(), error.path(), error.code().text(), error.position(), error.line(), error.error(),
				error.reason() == null ? null : error.reason().text(), error.message());
	}

	/** @param position the index in the text of an expression; {@code null} for another mistake */
	static ReportedError of(String alias, String path, MistakeCode code, Integer position) {
		return of(alias, path, code.text(), position, null, null, null, code.message());
	}

	/** @param line the number of the line in the code of a script; {@code null} when the script engine gives none */
	static ReportedError ofCode(String alias, String path, MistakeCode code, Integer line) {
		return of(alias, path, code.text(), null, line, null, null, code.message());
	}

	private static ReportedError of(String alias, String path, String code, Integer position, Integer line, String error,
			String reason, String message) {
		return path.length() > MAX_PATH_CHARACTERS
				? new ReportedError(alias, NodePath.of(alias), code, null, reason, null, null, ERROR_WITH_A_LONG_PATH)
				: new ReportedError(alias, path, code, position, line, error, reason, null, null, null, message);
	}

}
