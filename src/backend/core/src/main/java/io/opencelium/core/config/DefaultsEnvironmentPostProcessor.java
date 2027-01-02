package io.opencelium.core.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.logging.Log;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.boot.mongodb.autoconfigure.MongoProperties;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.execution.host.DataDirDefaults;

public final class DefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	public static final String PROPERTY_SOURCE_NAME = "openceliumDefaults";

	static final String DEFAULT_MONGODB_URI = "mongodb://localhost:27017/opencelium";

	static final String SELF_HOST_LOG_CORRELATION_PATTERN = "[%X{tenant:-" + TenantId.SELF_HOST + "}] ";

	static final String CLOUD_LOG_CORRELATION_PATTERN = "[%X{tenant:--}] ";

	private static final String BOOT3_MONGODB_URI = "spring.data.mongodb.uri";

	private final Log log;

	private final DataDirDefaults dataDirDefaults;

	public DefaultsEnvironmentPostProcessor(DeferredLogFactory logFactory) {
		this(logFactory, DataDirDefaults.forThisHost());
	}

	DefaultsEnvironmentPostProcessor(DeferredLogFactory logFactory, DataDirDefaults dataDirDefaults) {
		this.log = logFactory.getLog(DefaultsEnvironmentPostProcessor.class);
		this.dataDirDefaults = dataDirDefaults;
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		applyDefaults(environment);
	}

	public void applyDefaults(ConfigurableEnvironment environment) {
		Binder binder = Binder.get(environment);
		Map<String, Object> defaults = new LinkedHashMap<>();

		Optional<String> configuredMode = BootstrapProperties.read(binder, OpenCeliumProperties.DEPLOYMENT_MODE);
		if (configuredMode.isEmpty()) {
			defaults.put(OpenCeliumProperties.DEPLOYMENT_MODE, DeploymentMode.DEFAULT.propertyValue());
		}
		if (BootstrapProperties.read(binder, OpenCeliumProperties.DATA_DIR).isEmpty()) {
			defaults.put(OpenCeliumProperties.DATA_DIR, dataDirDefaults.resolve().toString());
		}

		if (BootstrapProperties.read(binder, BOOT3_MONGODB_URI).isPresent()) {
			log.warn(BOOT3_MONGODB_URI + " is set but ignored; Spring Boot 4 reads " + BootstrapProperties.MONGODB_URI
					+ " (did you mean " + BootstrapProperties.MONGODB_URI + "?)");
		}
		Optional<DeploymentMode> mode = configuredMode.isEmpty() ? Optional.of(DeploymentMode.DEFAULT)
				: DeploymentMode.parse(configuredMode.get());
		MongoProperties mongo = BootstrapProperties.bindMongo(binder, new MongoProperties());
		if (mode.map(DeploymentMode::mongoUriHasDefault).orElse(false) && mongo.getUri() == null
				&& BootstrapProperties.mongoAddressPropertiesSet(mongo).isEmpty()) {
			defaults.put(BootstrapProperties.MONGODB_URI, DEFAULT_MONGODB_URI);
		}
		if (BootstrapProperties.read(binder, BootstrapProperties.LOG_CORRELATION_PATTERN).isEmpty()) {
			mode.map(DefaultsEnvironmentPostProcessor::logCorrelationPattern)
					.ifPresent(pattern -> defaults.put(BootstrapProperties.LOG_CORRELATION_PATTERN, pattern));
		}

		if (defaults.isEmpty()) {
			return;
		}
		environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
		defaults.forEach((name, value) -> log.info(name + " = " + value + " (default)"));
	}

	private static String logCorrelationPattern(DeploymentMode mode) {
		return switch (mode) {
			case SELF_HOST -> SELF_HOST_LOG_CORRELATION_PATTERN;
			case CLOUD -> CLOUD_LOG_CORRELATION_PATTERN;
		};
	}

	@Override
	public int getOrder() {
		// After ConfigDataEnvironmentPostProcessor, so that application.yml is loaded.
		return Ordered.LOWEST_PRECEDENCE;
	}

}
