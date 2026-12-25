package io.opencelium.execution.secrets;

import io.opencelium.common.transport.JobMessage;

/**
 * A job message that core signed, after the engine opened it. The one who gets it closes the key when nothing uses it any
 * more.
 *
 * @param message the data of the run
 * @param key     the key of the run, which is open
 */
public record OpenedJobMessage(JobMessage message, RunKey key) {

}
