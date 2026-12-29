package io.opencelium.common.transport;

/**
 * The applied settings of a workflow for 1 run. Core calculated them from the choices of the workflow, the admin limits
 * and the defaults, so the engine compares no choice with a limit.
 */
public record RunSettings(String timeZone, long maxDurationSeconds, boolean fullLog) {

}
