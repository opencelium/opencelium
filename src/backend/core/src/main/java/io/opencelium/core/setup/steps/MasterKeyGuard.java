package io.opencelium.core.setup.steps;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

import com.mongodb.MongoException;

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
import io.opencelium.execution.host.BootstrapPropertyException;

public final class MasterKeyGuard {

	private static final String KEY_FILE_VARIABLE = "OPENCELIUM_MASTERKEYFILE";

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
		Optional<RootKeySource> found = probe(masterKey);
		Path dataDirKey = dataDir.resolve(RootKeyResolver.DATA_DIR_FILE_NAME);
		return switch (check(connection, masterKey)) {
			case NONE -> false;
			case READABLE -> true;
			case NO_MASTER_KEY -> throw noMasterKey(connection, dataDirKey);
			case OTHER_MASTER_KEY -> throw otherMasterKey(connection, place(found, dataDirKey, environment));
			case DAMAGED -> throw damaged(connection);
		};
	}

	Optional<String> keyFileProblem(MongoConnection connection, Path file) {
		var masterKey = new RootKeyResolver(DeploymentMode.SELF_HOST, name -> null, Optional.of(file), file.getParent(),
				new RootKeyGenerator());
		return check(connection, masterKey) == StoredDataKeys.OTHER_MASTER_KEY
				? Optional.of(cannotDecrypt(file.toString(), connection) + " Give the file of the original master key.")
				: Optional.empty();
	}

	private StoredDataKeys check(MongoConnection connection, RootKeyResolver masterKey) {
		try {
			return storedDataKeys.apply(connection, masterKey);
		}
		catch (MongoException ex) {
			// Not the driver's message: it can quote the connection string.
			throw unreadable(connection, ex.getClass().getSimpleName());
		}
	}

	private static SetupFailedException noMasterKey(MongoConnection connection, Path dataDirKey) {
		return SetupFailedException.failure(KeyStartupException.RESTORE_OR_RESET, "", "The "
				+ database(connection) + " holds encrypted data keys, but no master key was found: "
				+ RootKeyResolver.ENV_VARIABLE + " is not set, and " + dataDirKey + " does not exist. Set "
				+ RootKeyResolver.ENV_VARIABLE + " to the original master key, or copy the original key file to "
				+ dataDirKey + ", also when this installation named the key file in its configuration. Then run the"
				+ " setup again. The setup generates no new master key: a new key cannot read the stored secrets.");
	}

	private static SetupFailedException otherMasterKey(MongoConnection connection, String place) {
		return SetupFailedException.failure(KeyStartupException.RESTORE_OR_RESET, "", cannotDecrypt(place, connection)
				+ " If this is the wrong database, run the setup again with the correct one. If not, give the original"
				+ " master key in only 1 variable, and remove the other one: " + RootKeyResolver.ENV_VARIABLE
				+ " with the master key, or " + KEY_FILE_VARIABLE + " with the path of its file. Then run the setup"
				+ " again. The setup wrote nothing.");
	}

	private static SetupFailedException damaged(MongoConnection connection) {
		return SetupFailedException.failure("The oldest data key in the " + database(connection) + " is damaged, so"
				+ " OpenCelium cannot decrypt the stored credentials. Restore the collection '"
				+ WrappedDekProbe.COLLECTION + "' from a database backup, then run the setup again.");
	}

	private static String cannotDecrypt(String place, MongoConnection connection) {
		return "The master key in " + place + " cannot decrypt the data keys in the " + database(connection) + ".";
	}

	/** With the name: {@code spring.mongodb.database} wins over the path of the URI, which can also be absent. */
	private static String database(MongoConnection connection) {
		return "database '" + connection.databaseName() + "' of MongoDB at " + connection.redacted();
	}

	private static String place(Optional<RootKeySource> found, Path dataDirKey, EnvironmentSnapshot environment) {
		return switch (found.orElseThrow()) {
			case ENV -> "the variable " + RootKeyResolver.ENV_VARIABLE;
			case FILE -> environment.value(OpenCeliumProperties.MASTER_KEY_FILE)
					.map(file -> file.text() + " (from " + file.variable() + ")").orElseThrow();
			case DATA_DIR, GENERATED -> dataDirKey.toString();
		};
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
