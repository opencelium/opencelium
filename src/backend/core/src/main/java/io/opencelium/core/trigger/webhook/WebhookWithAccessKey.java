package io.opencelium.core.trigger.webhook;

/// Only for the response that shows a new access key 1 time.
record WebhookWithAccessKey(WebhookView webhook, AccessKey accessKey) {

}
