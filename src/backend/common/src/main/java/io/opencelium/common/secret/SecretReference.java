package io.opencelium.common.secret;

import io.opencelium.common.tenant.TenantId;

public record SecretReference(TenantId owner, String id) {

}
