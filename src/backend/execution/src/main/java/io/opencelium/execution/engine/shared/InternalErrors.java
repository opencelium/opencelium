package io.opencelium.execution.engine.shared;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.transport.ReportedError;

public final class InternalErrors {

	private static final Log LOG = LogFactory.getLog(InternalErrors.class);

	private static final String CODE = "internal-error";

	private static final String MESSAGE = "The engine has a defect, or its memory is not sufficient. Give the error ID to"
			+ " the operator of OpenCelium: the application log has the cause with this ID.";

	private InternalErrors() {
	}

	public static ReportedError ofRun(String run, Throwable defect) {
		return log("The run " + run, null, null, defect);
	}

	public static ReportedError ofNode(String run, String alias, Throwable defect) {
		return log("The node " + alias + " of the run " + run, alias, NodePath.of(alias), defect);
	}

	/** For an error that exists before the run has a defect, because the JVM can have no memory for it then. */
	public static ReportedError inAdvance() {
		return errorWith(UUID.randomUUID().toString(), null, null);
	}

	public static void tryToLog(String run, ReportedError error, Throwable defect) {
		try {
			LOG.error(lineOf("The run " + run, error.errorId(), defect));
		}
		catch (RuntimeException | Error _) {
			// The caller must still end its run, and a line about this failure needs the same memory.
		}
	}

	private static ReportedError log(String place, String alias, String path, Throwable defect) {
		String errorId = UUID.randomUUID().toString();
		LOG.error(lineOf(place, errorId, defect));
		return errorWith(errorId, alias, path);
	}

	private static String lineOf(String place, String errorId, Throwable defect) {
		return place + " failed with the internal error " + errorId + "." + linesOf(defect);
	}

	private static ReportedError errorWith(String errorId, String alias, String path) {
		return new ReportedError(alias, path, CODE, null, null, null, errorId, MESSAGE);
	}

	/**
	 * Without the text of any exception, because it can hold a value of the run, for example a credential. For the same
	 * reason, give no exception of a run to a logger: a logger writes its text.
	 */
	public static String linesOf(Throwable defect) {
		StringBuilder lines = new StringBuilder();
		Set<Throwable> written = Collections.newSetFromMap(new IdentityHashMap<>());
		String start = "\n";
		// Each one 1 time: an exception can be in the causes of its own cause.
		for (Throwable cause = defect; cause != null && written.add(cause); cause = cause.getCause()) {
			lines.append(start).append(cause.getClass().getName());
			for (StackTraceElement line : cause.getStackTrace()) {
				lines.append("\n\tat ").append(line);
			}
			start = "\nCaused by: ";
		}
		return lines.toString();
	}

}
