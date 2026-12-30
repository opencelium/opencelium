package io.opencelium.core.trigger.webhook;

public record CalledWebhook(String key, String workflowKey, String name) {

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "CalledWebhook[key=" + key + ", workflowKey=" + workflowKey + "]";
	}

}
