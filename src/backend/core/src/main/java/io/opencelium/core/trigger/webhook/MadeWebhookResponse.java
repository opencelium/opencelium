package io.opencelium.core.trigger.webhook;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "MadeWebhook", description = "The read form of the new webhook, and its access key.")
record MadeWebhookResponse(@JsonUnwrapped WebhookResponse webhook,
		@Schema(description = "The access key: the secret that a caller sends to the webhook. No other response shows it,"
				+ " and core keeps only a hash of it.") String accessKey) {

	static MadeWebhookResponse of(MakeResult.Made made) {
		return new MadeWebhookResponse(WebhookResponse.of(made.webhook()), made.accessKey().text());
	}

	/// Without the access key: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "MadeWebhookResponse[webhook=" + webhook + ", accessKey=****]";
	}

}
