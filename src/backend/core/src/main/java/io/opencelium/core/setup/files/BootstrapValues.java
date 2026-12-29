package io.opencelium.core.setup.files;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.mongo.MongoConnection;

public record BootstrapValues(DeploymentMode deploymentMode, Path dataDir, int port, Optional<String> mongoUri,
		Optional<Path> masterKeyFile, Set<String> fromEnvironment) {

	public BootstrapValues {
		Objects.requireNonNull(deploymentMode, "deploymentMode");
		Objects.requireNonNull(dataDir, "dataDir");
		Objects.requireNonNull(mongoUri, "mongoUri");
		Objects.requireNonNull(masterKeyFile, "masterKeyFile");
		fromEnvironment = Set.copyOf(fromEnvironment);
		if (port < 1 || port > 65535) {
			throw new IllegalArgumentException("Port " + port + " is not between 1 and 65535.");
		}
	}

	public BootstrapValues(DeploymentMode deploymentMode, Path dataDir, int port, String mongoUri,
			Optional<Path> masterKeyFile) {
		this(deploymentMode, dataDir, port, Optional.of(mongoUri), masterKeyFile, Set.of());
	}

	public BootstrapValues(DeploymentMode deploymentMode, Path dataDir, int port, String mongoUri) {
		this(deploymentMode, dataDir, port, mongoUri, Optional.empty());
	}

	/** Without the database password that the URI holds. */
	@Override
	public String toString() {
		return "BootstrapValues[deploymentMode=" + deploymentMode + ", dataDir=" + dataDir + ", port=" + port
				+ ", mongoUri=" + mongoUri.map(MongoConnection::redact) + ", masterKeyFile=" + masterKeyFile
				+ ", fromEnvironment=" + fromEnvironment + "]";
	}

}
