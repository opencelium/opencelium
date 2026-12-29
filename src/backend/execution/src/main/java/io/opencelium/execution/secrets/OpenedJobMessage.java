package io.opencelium.execution.secrets;

import io.opencelium.common.transport.JobMessage;

/** The receiver must close {@code key}. */
public record OpenedJobMessage(JobMessage message, RunKey key) {

}
