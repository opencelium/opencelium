package io.opencelium.core.trigger.webhook;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebhookWithAccessKey", description = "The read form of a webhook, and its new access key.")
record WebhookWithAccessKeyResponse(@JsonUnwrapped WebhookResponse webhook,
		@Schema(description = "The access key: the secret that a caller sends to the webhook. No other response shows it,"
				+ " and core keeps only a hash of it.") String accessKey) {

	static WebhookWithAccessKeyResponse of(WebhookWithAccessKey webhook) {
		return new WebhookWithAccessKeyResponse(WebhookResponse.of(webhook.webhook()), webhook.accessKey().text());
	}

	/// Without the access key: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "WebhookWithAccessKeyResponse[webhook=" + webhook + ", accessKey=****]";
	}

}
