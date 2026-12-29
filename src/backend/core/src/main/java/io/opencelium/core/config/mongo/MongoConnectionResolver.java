package io.opencelium.core.config.mongo;

import io.opencelium.common.tenant.TenantId;

public interface MongoConnectionResolver {

	MongoConnection resolve(TenantId tenant);

}
