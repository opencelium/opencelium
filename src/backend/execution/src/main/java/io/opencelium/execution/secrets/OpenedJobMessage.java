package io.opencelium.execution.secrets;

import io.opencelium.common.transport.JobMessage;

/**
 * A job message that core signed, after the engine opened it.
 *
 * @param message the data of the run
 * @param key     the key of the run
 */
public record OpenedJobMessage(JobMessage message, RunKey key) {

}
