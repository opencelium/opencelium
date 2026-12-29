package io.opencelium.core.setup.steps;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.mongodb.MongoException;

import io.opencelium.core.config.BootstrapPropertyException;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;
import io.opencelium.core.secrets.keys.KeyStartupException;
import io.opencelium.core.secrets.keys.RootKeyGenerator;
import io.opencelium.core.secrets.keys.RootKeyResolver;
import io.opencelium.core.secrets.keys.RootKeySource;
import io.opencelium.core.secrets.keys.StoredDataKeys;
import io.opencelium.core.secrets.keys.WrappedDekProbe;
import io.opencelium.core.setup.exit.SetupFailedException;
import io.opencelium.core.setup.values.EnvironmentSnapshot;

public final class MasterKeyGuard {

	private final Function<MongoConnection, Optional<String>> ping;

	private final BiFunction<MongoConnection, RootKeyResolver, StoredDataKeys> storedDataKeys;

	public MasterKeyGuard() {
		this(new MongoStartupPing()::check, WrappedDekProbe::check);
	}

	public MasterKeyGuard(Function<MongoConnection, Optional<String>> ping,
			BiFunction<MongoConnection, RootKeyResolver, StoredDataKeys> storedDataKeys) {
		this.ping = Objects.requireNonNull(ping, "ping");
		this.storedDataKeys = Objects.requireNonNull(storedDataKeys, "storedDataKeys");
	}

	public boolean run(MongoConnection connection, Path dataDir, EnvironmentSnapshot environment) {
		ping.apply(connection).ifPresent(cause -> {
			throw unreadable(connection, cause);
		});
		RootKeyResolver masterKey = masterKey(dataDir, environment);
		probe(masterKey);
		StoredDataKeys dataKeys;
		try {
			dataKeys = storedDataKeys.apply(connection, masterKey);
		}
		catch (MongoException ex) {
			// Not the driver's message: it can quote the connection string.
			throw unreadable(connection, ex.getClass().getSimpleName());
		}
		if (dataKeys == StoredDataKeys.NO_MASTER_KEY) {
			Path dataDirKey = dataDir.resolve(RootKeyResolver.DATA_DIR_FILE_NAME);
			throw SetupFailedException.failure(KeyStartupException.RESTORE_OR_RESET, "", "MongoDB at "
					+ connection.redacted() + " holds encrypted data keys, but no master key was found: "
					+ RootKeyResolver.ENV_VARIABLE + " is not set, and " + dataDirKey + " does not exist. Set "
					+ RootKeyResolver.ENV_VARIABLE + " to the original master key, or copy the original key file to "
					+ dataDirKey + ", also when this installation named the key file in its configuration. Then run the"
					+ " setup again. The setup generates no new master key: a new key cannot read the stored secrets.");
		}
		return dataKeys != StoredDataKeys.NONE;
	}

	Optional<String> keyFileProblem(MongoConnection connection, Path file) {
		return Optional.empty();
	}

	private static RootKeyResolver masterKey(Path dataDir, EnvironmentSnapshot environment) {
		Optional<Path> keyFile = environment.value(OpenCeliumProperties.MASTER_KEY_FILE)
				.map(value -> Path.of(value.text()));
		return new RootKeyResolver(DeploymentMode.SELF_HOST, name -> environment.text(name).orElse(null), keyFile,
				dataDir, new RootKeyGenerator());
	}

	private static Optional<RootKeySource> probe(RootKeyResolver masterKey) {
		try {
			return masterKey.probe();
		}
		catch (BootstrapPropertyException ex) {
			throw SetupFailedException.failure(ex.getMessage() + ex.action().map(action -> " " + action).orElse(""));
		}
	}

	private static SetupFailedException unreadable(MongoConnection connection, String cause) {
		return SetupFailedException.failure("Cannot read MongoDB at " + connection.redacted() + ": " + cause
				+ ". The master key step must know whether the database holds encrypted data keys. Start MongoDB or"
				+ " correct the URI, then run the setup again.");
	}

}
