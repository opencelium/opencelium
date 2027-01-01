package io.opencelium.execution.engine;

import io.opencelium.common.tenant.TenantId;

public record SavedRun(String run, TenantId tenant) {

}
