package io.opencelium.core.trigger.webhook;

import org.jspecify.annotations.Nullable;

/// Only for a response that can show a new key 1 time. A key is null when core did not make it in this request: no
/// response shows the signature key of a sender.
record WebhookWithNewKey(WebhookWithLastRun webhook, @Nullable AccessKey accessKey,
		@Nullable SignatureKey signatureKey) {

	boolean showsAKey() {
		return accessKey != null || signatureKey != null;
	}

}
