package io.opencelium.core.trigger.webhook;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.monitoring.RunOfATrigger;

/// `lastRun` is null when the webhook has no run that core can read.
record WebhookWithLastRun(WebhookView webhook, @Nullable RunOfATrigger lastRun) {

}
