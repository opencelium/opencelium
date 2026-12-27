package io.opencelium.execution.engine.shared;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.transport.ReportedError;

/**
 * Makes the error of a run from a defect of the engine or a fault of the JVM, for example not sufficient memory. The
 * OpenCelium user gets only an error ID. The application log gets the same ID with the cause, so an operator finds the
 * cause of the error that the OpenCelium user sees.
 * <p>
 * The text of an exception can hold a value of the run, for example a credential. So the log line has only the class and
 * the lines of the exception and of each of its causes. The exception itself never goes to a logger, because a logger
 * writes its text. An application that fails a run before the engine gets it writes its log line with {@link #linesOf} too.
 */
public final class InternalErrors {

	private static final Log LOG = LogFactory.getLog(InternalErrors.class);

	private static final String CODE = "internal-error";

	private static final String MESSAGE = "The engine has a defect, or its memory is not sufficient. Give the error ID to"
			+ " the operator of OpenCelium: the application log has the cause with this ID.";

	private InternalErrors() {
	}

	/**
	 * Writes the cause to the application log.
	 *
	 * @param run    the run ID
	 * @param defect the exception or the fault that ended the run outside each of its nodes
	 * @return the error of the full run, with a new error ID
	 */
	public static ReportedError ofRun(String run, Throwable defect) {
		return log("The run " + run, null, null, defect);
	}

	/**
	 * Writes the cause to the application log.
	 *
	 * @param run    the run ID
	 * @param alias  the alias of the node
	 * @param defect the exception or the fault that ended the node
	 * @return the error at the node, with a new error ID
	 */
	public static ReportedError ofNode(String run, String alias, Throwable defect) {
		return log("The node " + alias + " of the run " + run, alias, NodePath.of(alias), defect);
	}

	/**
	 * Makes the error of a full run before the run has a defect, because the JVM possibly has no memory for {@link #ofRun}
	 * then. The application log gets the error ID only with {@link #tryToLog}.
	 *
	 * @return the error of the full run, with a new error ID
	 */
	public static ReportedError inAdvance() {
		return errorWith(UUID.randomUUID().toString(), null, null);
	}

	/**
	 * Writes the cause to the application log, for an error of {@link #inAdvance}. No failure comes out of the call: without
	 * the memory for the line, the log does not have it, and the caller can still end its run.
	 *
	 * @param run    the run ID
	 * @param error  the error of the run
	 * @param defect the exception or the fault that ended the run
	 */
	public static void tryToLog(String run, ReportedError error, Throwable defect) {
		try {
			LOG.error(lineOf("The run " + run, error.errorId(), defect));
		}
		catch (RuntimeException | Error _) {
			// Nothing is left to do: a line about this failure needs the same memory.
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
	 * Gives the cause of a defect for the application log, without the text of any exception. An exception can be in the
	 * causes of its own cause, so the result has each one 1 time.
	 *
	 * @param defect the exception or the fault
	 * @return the class and the stack lines of the defect and of each of its causes; the result starts with a line break
	 */
	public static String linesOf(Throwable defect) {
		StringBuilder lines = new StringBuilder();
		Set<Throwable> written = Collections.newSetFromMap(new IdentityHashMap<>());
		String start = "\n";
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
