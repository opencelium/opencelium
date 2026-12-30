package io.opencelium.core.trigger.webhook;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// `signatureHeader` is the name of the header with the signature, and null when the webhook has no signature.
public record CalledWebhook(String key, String workflowKey, String name, List<ExpectedParameter> parameters,
		@Nullable String signatureHeader) {

	public CalledWebhook {
		parameters = List.copyOf(parameters);
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "CalledWebhook[key=" + key + ", workflowKey=" + workflowKey + "]";
	}

}
