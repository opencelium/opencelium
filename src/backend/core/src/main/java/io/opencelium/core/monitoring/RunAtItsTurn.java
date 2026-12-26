package io.opencelium.core.monitoring;

import java.time.Instant;

/**
 * A run that got its turn: what its run record knows from the start, for the checks and for the job message.
 *
 * @param run         the run ID
 * @param workflowKey the workflow key; the run uses the last saved version at the turn
 * @param senderId    the user ID of the OpenCelium user who started the run
 * @param startedBy   who started the run, for the job message
 * @param startBefore the latest start time
 */
public record RunAtItsTurn(String run, String workflowKey, String senderId, StartedBy startedBy, Instant startBefore) {

}
