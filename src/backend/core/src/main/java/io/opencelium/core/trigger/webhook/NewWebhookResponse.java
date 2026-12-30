package io.opencelium.core.trigger.webhook;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@Schema(name = "NewWebhook", description = "The read form of a new webhook, and the key that core made for its call form.")
record NewWebhookResponse(@JsonUnwrapped WebhookResponse webhook,
		@JsonInclude(JsonInclude.Include.NON_NULL)
		@Schema(description = "The access key: the secret that a caller sends to the webhook. No other response shows it,"
				+ " and core keeps only a hash of it. The body does not have this field for the call form signed.")
		@Nullable String accessKey,
		@JsonInclude(JsonInclude.Include.NON_NULL)
		@Schema(description = "The signature key that core made: the secret with which the other system signs its calls. No"
				+ " other response shows it. The body has this field only for the call form signed, and only when the request"
				+ " did not have a signature key.")
		@Nullable String signatureKey) {

	static NewWebhookResponse of(NewWebhook made) {
		return new NewWebhookResponse(WebhookResponse.of(made.webhook()),
				made.accessKey() == null ? null : made.accessKey().text(),
				made.signatureKey() == null ? null : made.signatureKey().text());
	}

	/// Without the 2 keys: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "NewWebhookResponse[webhook=" + webhook + ", accessKey=****, signatureKey=****]";
	}

}
