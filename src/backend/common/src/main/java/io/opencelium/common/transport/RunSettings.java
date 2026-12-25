package io.opencelium.common.transport;

/**
 * The applied settings of a workflow for 1 run. Core calculated them from the choices of the workflow, the admin limits
 * and the defaults, so the engine compares no choice with a limit.
 *
 * @param timeZone           the time zone of the date functions: a zone name, or an offset
 * @param maxDurationSeconds the longest run time in seconds
 * @param fullLog            {@code true} when the run log keeps the requests and the responses
 */
public record RunSettings(String timeZone, long maxDurationSeconds, boolean fullLog) {

}
