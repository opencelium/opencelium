package io.opencelium.core.monitoring;

import java.util.List;
import java.util.Objects;

import io.opencelium.common.transport.ReportedError;

/**
 * A reason why a run failed: a reason for the full run, or a reason at 1 node of the workflow.
 *
 * @param code     the code of the reason, which does not change, for example {@code start-too-late}
 * @param message  the reason as a text for a person; it holds no secret and no value of a workflow
 * @param alias    the alias of the node; {@code null} for a reason for the full run
 * @param path     the JSON Pointer (RFC 6901) of the part of the node in the body of the workflow; {@code null} for a
 *                 reason for the full run
 * @param position the index of the incorrect character in the text of an expression, from 0; {@code null} for each reason
 *                 that is not about an expression itself
 * @param missing  the names of required items without a value; empty for each reason that is not about items. The names
 *                 in all reasons of a run together have a limit, so the list can be shorter than these items, or empty.
 */
public record RunError(String code, String message, String alias, String path, Integer position,
		List<String> missing) {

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
		this(code, message, alias, path, null, missing);
	}

	/** @return the reason that the engine found in the workflow */
	static RunError of(ReportedError error) {
		return new RunError(error.code(), error.message(), error.alias(), error.path(), error.position(), List.of());
	}

}
