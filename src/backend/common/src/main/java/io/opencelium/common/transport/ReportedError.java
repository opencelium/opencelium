package io.opencelium.common.transport;

/**
 * 1 error of a run, as the engine reports it: a reason of a failed run, an error after the stop of a run, or the error of a
 * node whose failure does not stop the run. It holds no value of the workflow and no value of the run.
 *
 * @param alias      the alias of the node with the error; {@code null} for an error of the full run
 * @param path       the JSON Pointer (RFC 6901) of the part with the error in the body of the workflow, for example
 *                   {@code /draft/nodes/createCI_1/request/header/X-Team}. An error of the full node has the path of the
 *                   node, for example {@code /draft/nodes/loop_1}. An error in a setting of the workflow has the path of
 *                   the setting, for example {@code /settings/timeZone}, and no alias. {@code null} for each other error
 *                   of the full run.
 * @param code       the code of the error, for example {@code incorrect-value}; it does not change
 * @param position   only for an error in an expression, for example an unknown function, a secret at a place that does not
 *                   permit it, or a missing value: the index of the incorrect character or of the start of the incorrect
 *                   part in the text of the expression, from 0. {@code null} for each other error, and for a reference in an
 *                   expression that the engine cannot read.
 * @param line       only for an error in the code of a script: the number of the line in the code, from 1. {@code null} for
 *                   each other error, and when the script engine gives no line.
 * @param error      only for a script that stops with an error: the name of the error, for example {@code TypeError};
 *                   {@code null} for each other error
 * @param reason     only for the code {@code missing-value}: why the run has no value, for example {@code no-place};
 *                   {@code null} for each other code
 * @param step       only when an authentication step of the connector fails, or when the engine cannot make it after an
 *                   earlier request of the node: the ID of this step in the invoker; {@code null} for each other error
 * @param statusCode only for a failed request: the status code of the response, for an error with a step the one of this
 *                   step; {@code null} for each other error, and for a request without a response
 * @param errorId    only for the code {@code internal-error}: the ID that is also in the application log, together with
 *                   the cause; {@code null} for each other code
 * @param message    the cause and the repair, for the OpenCelium user
 */
public record ReportedError(String alias, String path, String code, Integer position, Integer line, String error,
		String reason, String step, Integer statusCode, String errorId, String message) {

	/** An error that is not in the code of a script. The parameters are the ones of the record. */
	public ReportedError(String alias, String path, String code, Integer position, String reason, String step,
			Integer statusCode, String errorId, String message) {
		this(alias, path, code, position, null, null, reason, step, statusCode, errorId, message);
	}

	/** An error that belongs to no authentication step. The parameters are the ones of the record. */
	public ReportedError(String alias, String path, String code, Integer position, String reason, Integer statusCode,
			String errorId, String message) {
		this(alias, path, code, position, reason, null, statusCode, errorId, message);
	}

	/** A mistake in the workflow, which needs no value of the run. The parameters are the ones of the record. */
	public ReportedError(String alias, String path, String code, Integer position, String message) {
		this(alias, path, code, position, null, null, null, message);
	}

}
