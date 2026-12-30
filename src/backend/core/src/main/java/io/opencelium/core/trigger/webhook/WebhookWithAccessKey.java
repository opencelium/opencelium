package io.opencelium.core.trigger.webhook;

/// Only for the response that shows a new access key 1 time.
record WebhookWithAccessKey(WebhookWithLastRun webhook, AccessKey accessKey) {

}
