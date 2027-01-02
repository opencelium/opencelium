package io.opencelium.core.setup.steps;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.StaticMongoConnectionResolver;
import io.opencelium.startup.BootstrapPropertyException;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.ValueSource;

public final class SetupContext extends SetupAnswers {

	public static final DeploymentMode DEPLOYMENT_MODE = DeploymentMode.SELF_HOST;

	/**
	 * Fixed by the product, without a forced change at the first login. The setup prints it on the console; no logger
	 * must get it.
	 */
	public static final String FIRST_ADMIN_PASSWORD = "1234";

	public static final String DEFAULT_ADMIN_USERNAME = "admin";

	public static final String LOGIN_PAGE = "/login";

	public static final String MONGO_URI_VARIABLE = "OC_MONGO_URI";

	public static final SetupProperty MODE = SetupProperty.text(OpenCeliumProperties.DEPLOYMENT_MODE);

	static final SetupProperty MASTER_KEY_FILE = SetupProperty.path(OpenCeliumProperties.MASTER_KEY_FILE);

	static final SetupProperty MONGODB_URI = SetupProperty.secret(BootstrapProperties.MONGODB_URI,
			MONGO_URI_VARIABLE);

	private static final String MONGODB = "MongoDB";

	private static final String MASTER_KEY = "Master key";

	private Path dataDir;

	private Integer port;

	private String mongoUri;

	private MongoConnection mongoConnection;

	private String adminUsername;

	public SetupContext(ValueSource values) {
		super(values);
		String mode = DEPLOYMENT_MODE.propertyValue();
		add("Mode", mode, MODE, mode);
	}

	public Optional<Path> dataDir() {
		return Optional.ofNullable(dataDir);
	}

	public void setDataDir(Path dataDir) {
		this.dataDir = dataDir;
	}

	public OptionalInt port() {
		return port == null ? OptionalInt.empty() : OptionalInt.of(port);
	}

	public void setPort(int port) {
		this.port = port;
	}

	public Optional<String> mongoUri() {
		return Optional.ofNullable(mongoUri);
	}

	public void setMongoUri(String mongoUri) {
		this.mongoUri = mongoUri;
		this.mongoConnection = null;
		add(Answer.given(MONGODB, MongoConnection.redact(mongoUri), MONGODB_URI, mongoUri));
	}

	public void setMongoConnection(MongoConnection connection, List<String> variables) {
		this.mongoConnection = Objects.requireNonNull(connection, "connection");
		this.mongoUri = null;
		add(Answer.fromEnvironment(MONGODB, connection.redacted(), MONGODB_URI, variables));
	}

	public MongoConnection mongoConnection() {
		if (mongoConnection != null) {
			return mongoConnection;
		}
		String uri = mongoUri().orElseThrow(() -> new IllegalStateException("The MongoDB step did not run."));
		try {
			mongoConnection = StaticMongoConnectionResolver.parseUri(uri);
			return mongoConnection;
		}
		catch (BootstrapPropertyException ex) {
			// Each parse of a mongodb+srv URI reads DNS, so it can fail here after the step accepted the URI.
			throw SetupFailedException.failure(ex.getMessage());
		}
	}

	/** The start finds a master key in the data directory itself, so no file names it. */
	public void setMasterKeyInDataDir(String source) {
		add(Answer.inNoFile(MASTER_KEY, source, List.of()));
	}

	public void setMasterKeyFile(Path file) {
		add(Answer.given(MASTER_KEY, "the key file " + file, MASTER_KEY_FILE, file.toString()));
	}

	public void setMasterKeyFromVariable(String source, String variable) {
		add(Answer.inNoFile(MASTER_KEY, source, List.of(variable)));
	}

	public Optional<String> adminUsername() {
		return Optional.ofNullable(adminUsername);
	}

	public void setAdminUsername(String adminUsername) {
		this.adminUsername = Objects.requireNonNull(adminUsername, "adminUsername");
	}

}
