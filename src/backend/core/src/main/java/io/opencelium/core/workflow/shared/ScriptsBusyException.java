package io.opencelium.core.workflow.shared;

/**
 * The workflow can be correct, so this is no error of the check: an endpoint must answer it with
 * {@link WorkflowError#SCRIPTS_BUSY}.
 */
public final class ScriptsBusyException extends RuntimeException {

	public ScriptsBusyException() {
		super("The scripts of a request got no check in time.");
	}

}
