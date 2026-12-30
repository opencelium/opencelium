package io.opencelium.core.trigger.call;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebhookCall", description = "The answer to a successful call of a webhook.")
record CallResponse(@Schema(description = "The run ID of the new run.") String run) {

}
