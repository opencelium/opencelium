package io.opencelium.core.trigger.webhook;

import org.jspecify.annotations.Nullable;

/// Only for the response to the make, which shows a new key 1 time. `accessKey` is null for a webhook with signed calls,
/// and `signatureKey` is null when core did not make one: no response shows the signature key of a sender.
record NewWebhook(WebhookWithLastRun webhook, @Nullable AccessKey accessKey, @Nullable SignatureKey signatureKey) {

}
