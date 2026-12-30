package io.opencelium.core.trigger.webhook;

import java.util.List;

public record CalledWebhook(String key, String workflowKey, String name) {

	public CalledWebhook(String key, String workflowKey, String name, List<ExpectedParameter> parameters) {
		this(key, workflowKey, name);
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "CalledWebhook[key=" + key + ", workflowKey=" + workflowKey + "]";
	}

}
