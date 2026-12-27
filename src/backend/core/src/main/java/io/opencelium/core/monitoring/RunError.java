package io.opencelium.core.monitoring;

import java.util.List;
import java.util.Objects;

import io.opencelium.common.transport.ReportedError;

/**
 * An error of a run, for the full run or at 1 node of the workflow: a reason why the run failed, an error after its stop, or
 * the error of a node whose failure did not stop the run.
 *
 * @param code       the code of the reason, which does not change, for example {@code start-too-late}
 * @param message    the reason as a text for a person; it holds no secret and no value of a workflow
 * @param alias      the alias of the node; {@code null} for a reason for the full run
 * @param path       the JSON Pointer (RFC 6901) of the part of the node or of the setting in the body of the workflow;
 *                   {@code null} for each other reason for the full run
 * @param position   the index of the incorrect character or of the start of the incorrect part in the text of an
 *                   expression, from 0; {@code null} for each reason that is not in an expression, and for a reference in
 *                   an expression that the engine cannot read
 * @param line       the number of the line in the code of a script, from 1; {@code null} for each reason that is not in the
 *                   code of a script, and when the script engine gives no line
 * @param error      the name of the error that stopped a script, for example {@code TypeError}; {@code null} for each other
 *                   reason
 * @param reason     why the run has no value for a field, for example {@code no-place}; {@code null} for each other reason
 * @param step       the ID of the authentication step of the connector that failed; {@code null} for each other reason
 * @param statusCode the status code of the response to a failed request, for a reason with a step the one of this step;
 *                   {@code null} for each other reason, and for a request without a response
 * @param errorId    the ID of an internal error of the engine, which is in the application log too; {@code null} for each
 *                   other reason
 * @param missing    the names of required items without a value; empty for each reason that is not about items. The names
 *                   in all reasons of a run together have a limit, so the list can be shorter than these items, or empty.
 */
public record RunError(String code, String message, String alias, String path, Integer position, Integer line,
		String error, String reason, String step, Integer statusCode, String errorId, List<String> missing) {

	public RunError {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(message, "message");
		missing = List.copyOf(missing);
	}

	/** A reason for the full run. */
	public RunError(String code, String message) {
		this(code, message, null, null, List.of());
	}

	/** A reason at a node that is not about an expression. The parameters are the ones of the record. */
	public RunError(String code, String message, String alias, String path, List<String> missing) {
		this(code, message, alias, path, null, null, null, null, null, null, null, missing);
	}

	/** @return the reason that the engine reported */
	static RunError of(ReportedError error) {
		return new RunError(error.code(), error.message(), error.alias(), error.path(), error.position(), error.line(),
				error.error(), error.reason(), error.step(), error.statusCode(), error.errorId(), List.of());
	}

}
