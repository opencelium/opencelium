package io.opencelium.core.workflow.shared;

/**
 * No thread of the script engine was free in the time that a request can wait, or a different request of the same
 * OpenCelium user still checked its scripts. So core did not examine the code of each script of the workflow. Core keeps
 * nothing, and the response is {@link WorkflowError#SCRIPTS_BUSY}. It is no result of the examination, because the
 * workflow can be correct: the same request can succeed later.
 */
public final class ScriptsBusyException extends RuntimeException {

	public ScriptsBusyException() {
		super("The scripts of a request got no check in time.");
	}

}
