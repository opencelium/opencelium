package io.opencelium.core.trigger.webhook;

import org.springframework.stereotype.Service;

import io.opencelium.core.tenant.CurrentTenant;

@Service
class WebhookDeletion {

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final CurrentTenant currentTenant;

	WebhookDeletion(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants, CurrentTenant currentTenant) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.currentTenant = currentTenant;
	}

	/// The record of the tenant comes last: a crash between the 2 writes must leave no webhook whose tenant a call cannot
	/// find. False when the webhook is gone already. Without an access condition: the caller must examine the access.
	boolean delete(String key) {
		boolean deleted = webhooks.delete(key);
		webhookTenants.delete(key, currentTenant.get());
		return deleted;
	}

}
