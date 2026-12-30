package io.opencelium.core.tenant;

import java.nio.file.Path;
import java.util.Optional;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;

/** Makes the real tenant runner for the unit tests of the other features, which have no Spring context. */
public final class TenantRunnerFixture {

	private TenantRunnerFixture() {
	}

	/** @return the tenant runner of the cloud mode, so that a test can use 2 tenants */
	public static TenantRunner inTheCloudMode() {
		return new TenantRunner(new OpenCeliumProperties(DeploymentMode.CLOUD, Path.of("data"), Optional.empty()));
	}

	public static TenantRunner inTheSelfHostMode() {
		return new TenantRunner(new OpenCeliumProperties(DeploymentMode.SELF_HOST, Path.of("data"), Optional.empty()));
	}

}
