package io.opencelium.core.trigger.webhook;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@Schema(name = "WebhookWithNewKey", description = "The read form of a webhook, and the key that core made in this"
		+ " request. A request that made no key has only the read form.")
record WebhookWithNewKeyResponse(@JsonUnwrapped WebhookResponse webhook,
		@JsonInclude(JsonInclude.Include.NON_NULL)
		@Schema(description = "The access key: the secret that a caller sends to the webhook. No other response shows it,"
				+ " and core keeps only a hash of it. The body has this field only when this request made the access key.")
		@Nullable String accessKey,
		@JsonInclude(JsonInclude.Include.NON_NULL)
		@Schema(description = "The signature key that core made: the secret with which the other system signs its calls. No"
				+ " other response shows it. The body has this field only when core made the signature key in this request,"
				+ " and never for a signature key from the request.")
		@Nullable String signatureKey) {

	static WebhookWithNewKeyResponse of(WebhookWithNewKey webhook) {
		return new WebhookWithNewKeyResponse(WebhookResponse.of(webhook.webhook()),
				webhook.accessKey() == null ? null : webhook.accessKey().text(),
				webhook.signatureKey() == null ? null : webhook.signatureKey().text());
	}

	/// Without the 2 keys: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "WebhookWithNewKeyResponse[webhook=" + webhook + ", accessKey=****, signatureKey=****]";
	}

}
