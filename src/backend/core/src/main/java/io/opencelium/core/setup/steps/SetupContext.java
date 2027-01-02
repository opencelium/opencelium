package io.opencelium.core.setup.steps;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.SequencedMap;

import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.StaticMongoConnectionResolver;
import io.opencelium.core.setup.exit.SetupFailedException;
import io.opencelium.core.setup.files.FilePlan;
import io.opencelium.core.setup.values.ValueSource;
import io.opencelium.execution.host.BootstrapPropertyException;

public final class SetupContext {

	public static final DeploymentMode DEPLOYMENT_MODE = DeploymentMode.SELF_HOST;

	/**
	 * Fixed by the product, without a forced change at the first login. The setup prints it on the console; no logger
	 * must get it.
	 */
	public static final String FIRST_ADMIN_PASSWORD = "1234";

	public static final String DEFAULT_ADMIN_USERNAME = "admin";

	public static final String LOGIN_PAGE = "/login";

	private final ValueSource values;

	private final FilePlan filePlan = new FilePlan();

	private Path dataDir;

	private Integer port;

	private String mongoUri;

	private MongoConnection mongoConnection;

	private List<String> mongoVariables = List.of();

	private String masterKeySource;

	private Path masterKeyFile;

	private String masterKeyVariable;

	private String adminUsername;

	private final SequencedMap<String, String> environment = new LinkedHashMap<>();

	public SetupContext() {
		this(ValueSource.PROMPTED);
	}

	public SetupContext(ValueSource values) {
		this.values = Objects.requireNonNull(values, "values");
	}

	public ValueSource values() {
		return values;
	}

	public DeploymentMode deploymentMode() {
		return DEPLOYMENT_MODE;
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
		this.mongoVariables = List.of();
	}

	public void setMongoConnection(MongoConnection connection, List<String> variables) {
		this.mongoConnection = Objects.requireNonNull(connection, "connection");
		this.mongoVariables = List.copyOf(variables);
		this.mongoUri = null;
	}

	public MongoConnection mongoConnection() {
		if (mongoConnection != null) {
			return mongoConnection;
		}
		if (mongoUri == null) {
			throw new IllegalStateException("The MongoDB step did not run.");
		}
		try {
			mongoConnection = StaticMongoConnectionResolver.parseUri(mongoUri);
			return mongoConnection;
		}
		catch (BootstrapPropertyException ex) {
			// Each parse of a mongodb+srv URI reads DNS, so it can fail here after the step accepted the URI.
			throw SetupFailedException.failure(ex.getMessage());
		}
	}

	public List<String> mongoVariables() {
		return mongoVariables;
	}

	public Optional<String> masterKeySource() {
		return Optional.ofNullable(masterKeySource);
	}

	public Optional<Path> masterKeyFile() {
		return Optional.ofNullable(masterKeyFile);
	}

	public void setMasterKey(String source, Optional<Path> file) {
		this.masterKeySource = Objects.requireNonNull(source, "source");
		this.masterKeyFile = file.orElse(null);
		this.masterKeyVariable = null;
	}

	public void setMasterKeyFromVariable(String source, String variable) {
		this.masterKeySource = Objects.requireNonNull(source, "source");
		this.masterKeyFile = null;
		this.masterKeyVariable = Objects.requireNonNull(variable, "variable");
	}

	public Optional<String> masterKeyVariable() {
		return Optional.ofNullable(masterKeyVariable);
	}

	public Optional<String> adminUsername() {
		return Optional.ofNullable(adminUsername);
	}

	public void setAdminUsername(String adminUsername) {
		this.adminUsername = Objects.requireNonNull(adminUsername, "adminUsername");
	}

	public SequencedMap<String, String> fromEnvironment() {
		var found = new LinkedHashMap<String, String>();
		for (String property : List.of(OpenCeliumProperties.DEPLOYMENT_MODE, OpenCeliumProperties.DATA_DIR,
				BootstrapProperties.SERVER_PORT)) {
			values.environment().value(property).ifPresent(value -> found.put(property, value.variable()));
		}
		return Collections.unmodifiableSequencedMap(found);
	}

	public SequencedMap<String, String> environment() {
		return Collections.unmodifiableSequencedMap(environment);
	}

	public void putEnvironment(String name, String value) {
		environment.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, "value"));
	}

	public FilePlan filePlan() {
		return filePlan;
	}

}
