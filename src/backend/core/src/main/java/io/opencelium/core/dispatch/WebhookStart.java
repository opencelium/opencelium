package io.opencelium.core.dispatch;

public record WebhookStart(String workflowKey, String webhook, String name) {

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WebhookStart[workflowKey=" + workflowKey + ", webhook=" + webhook + "]";
	}

}
