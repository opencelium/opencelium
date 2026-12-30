package io.opencelium.core.trigger.webhook;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;

@Service
class WebhookDeletion {

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final SignatureKeySecrets signatureKeys;

	private final CurrentTenant currentTenant;

	WebhookDeletion(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants,
			SignatureKeySecrets signatureKeys, CurrentTenant currentTenant) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.signatureKeys = signatureKeys;
		this.currentTenant = currentTenant;
	}

	/// The webhook comes first: a crash between 2 writes must leave no webhook that names a deleted secret, or whose tenant
	/// a call cannot find. False when the webhook is gone already. Without an access condition: the caller must examine
	/// the access.
	boolean delete(String key) {
		TenantId tenant = currentTenant.get();
		Optional<WebhookDocument> deleted = webhooks.delete(key);
		deleted.ifPresent(webhook -> signatureKeys.delete(tenant, key, webhook.signatureKeyId()));
		webhookTenants.delete(key, tenant);
		return deleted.isPresent();
	}

}
