package io.opencelium.core.dispatch;

import io.opencelium.common.transport.RunStartData;

public record WebhookStart(String workflowKey, String webhook, String name, RunStartData startData) {

	/// Without the name and the start data: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WebhookStart[workflowKey=" + workflowKey + ", webhook=" + webhook + "]";
	}

}
