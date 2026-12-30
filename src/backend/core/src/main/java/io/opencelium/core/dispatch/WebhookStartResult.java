package io.opencelium.core.dispatch;

public sealed interface WebhookStartResult {

	record Started(String run) implements WebhookStartResult {

	}

	record Skipped() implements WebhookStartResult {

	}

	record QueueFull() implements WebhookStartResult {

	}

	record WorkflowNotFound() implements WebhookStartResult {

	}

}
