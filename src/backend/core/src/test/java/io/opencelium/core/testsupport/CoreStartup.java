package io.opencelium.core.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.webmvc.test.autoconfigure.SpringBootMockMvcBuilderCustomizer;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.context.WebApplicationContext;

import io.opencelium.core.CoreApplication;
import io.opencelium.core.config.BootstrapProperties;
import io.opencelium.core.config.DeploymentMode;
import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.config.mongo.MongoConnectionResolver;
import io.opencelium.core.secrets.keys.RootKeyResolver;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;

/**
 * Starts the real application in-process, as {@code java -jar} would, without a web server. The operating system's
 * environment variables are replaced by the given ones, so a variable in the developer's shell (for example
 * {@code OC_MASTER_KEY}) cannot change the outcome. Close the returned context.
 * <p>
 * {@link #run(Map, Path, String...)} adds the data directory argument that every start needs, so a generated master
 * key never lands in the working tree. {@link #mongoUri(String)} and {@link #arg(String, String)} build the others.
 * {@link #runWithClock} also gives the application the clock of a test. {@link #runAsAnInstance} starts it as 1 more core
 * instance of the installation of a test, {@link #runAsACloudInstance} does this in the cloud mode, and {@link #mvcOf} sends
 * requests to it. {@link #failAtTheLastStepOfAnInstance} lets such a start fail. {@link #runInTheDataDirectory} starts an
 * instance again after its end or after a crash.
 */
public final class CoreStartup {

	/** The text of the exception of {@link #failAtTheLastStepOfAnInstance}. */
	public static final String FAILURE_OF_THE_LAST_STEP = "The last step of the start failed.";

	private CoreStartup() {
	}

	public static ConfigurableApplicationContext run(Map<String, String> environmentVariables, Path dataDir,
			String... moreArgs) {
		return run(environmentVariables, withDataDir(dataDir, moreArgs));
	}

	public static ConfigurableApplicationContext run(Map<String, String> environmentVariables, String... args) {
		return application(environmentVariables).run(args);
	}

	/**
	 * Starts the application as {@link #run(Map, Path, String...)} does, with the clock of a test in place of the clock
	 * of the application, so that the test moves the time of the started application.
	 */
	public static ConfigurableApplicationContext runWithClock(Clock clock, Map<String, String> environmentVariables,
			Path dataDir, String... moreArgs) {
		return applicationWithClock(clock, environmentVariables).run(withDataDir(dataDir, moreArgs));
	}

	/**
	 * Starts the application with its web server on a random port of 127.0.0.1. This instance has a data directory of its own
	 * ({@link #dataDirectoryOfAnotherInstance}), so it can run at the same time as the other instances of the test.
	 *
	 * @param mongoUri the database of the installation: {@link LocalMongo#uriFor}, or {@link LocalMongo#uriThrough} so that a
	 *                 test takes the database away from this instance only
	 */
	public static ConfigurableApplicationContext runAsAnInstance(Clock clock, Path dataDir, String mongoUri) {
		return applicationWithClock(clock, Map.of()).run(argsOfAnInstance(dataDir, mongoUri));
	}

	/**
	 * Starts the application as {@link #runAsAnInstance(Clock, Path, String)} does, and puts the record between core and the
	 * transport of this instance. So a test can hold the turns that this instance gives.
	 */
	public static ConfigurableApplicationContext runAsAnInstance(Clock clock, Path dataDir, String mongoUri,
			RecordedJobMessages jobMessages) {
		SpringApplication application = applicationWithClock(clock, Map.of());
		application.addInitializers(context -> ((GenericApplicationContext) context).registerBean("recordedJobMessages",
				RecordedJobMessages.class, () -> jobMessages));
		return application.run(argsOfAnInstance(dataDir, mongoUri));
	}

	/**
	 * Starts the application in the cloud mode, and else as {@link #runAsAnInstance(Clock, Path, String, RecordedJobMessages)}
	 * does. The first instance makes a new master key file in {@code dataDir}, and each instance has a copy of it.
	 *
	 * @param mongoUri  the system database
	 * @param databases gives the application the database of each tenant, for example {@link CloudTenant#databasesFor}
	 */
	public static ConfigurableApplicationContext runAsACloudInstance(Clock clock, Path dataDir, String mongoUri,
			MongoConnectionResolver databases, RecordedJobMessages jobMessages) {
		SpringApplication application = applicationWithClock(clock, Map.of());
		application.addInitializers(context -> {
			GenericApplicationContext beans = (GenericApplicationContext) context;
			beans.registerBean("recordedJobMessages", RecordedJobMessages.class, () -> jobMessages);
			beans.registerBean("databasesOfTheTenants", MongoConnectionResolver.class, () -> databases,
					definition -> definition.setPrimary(true));
		});
		return application.run(argsOfAnInstance(dataDir, mongoUri,
				arg(OpenCeliumProperties.DEPLOYMENT_MODE, DeploymentMode.CLOUD.propertyValue())));
	}

	/**
	 * Starts the application as {@link #runAsAnInstance(Clock, Path, String, RecordedJobMessages)} does, and the last step of
	 * this start fails: the application context and its web server started, but the application is never ready. The start
	 * throws.
	 *
	 * @param beforeTheFailure what the last step does before it fails, for example a wait
	 */
	public static void failAtTheLastStepOfAnInstance(Clock clock, Path dataDir, String mongoUri,
			RecordedJobMessages jobMessages, Runnable beforeTheFailure) {
		SpringApplication application = applicationWithClock(clock, Map.of());
		application.addInitializers(context -> {
			GenericApplicationContext beans = (GenericApplicationContext) context;
			beans.registerBean("recordedJobMessages", RecordedJobMessages.class, () -> jobMessages);
			beans.registerBean("failingLastStep", ApplicationRunner.class, () -> _ -> {
				beforeTheFailure.run();
				throw new IllegalStateException(FAILURE_OF_THE_LAST_STEP);
			});
		});
		application.run(argsOfAnInstance(dataDir, mongoUri)).close();
	}

	/**
	 * The last step runs after each {@link ApplicationRunner} and before core knows that it is ready. Its exception lets the
	 * start fail.
	 */
	public static ConfigurableApplicationContext runInTheDataDirectory(Clock clock, Path dataDirectory, String mongoUri,
			Runnable lastStep, BeanPostProcessor... beanChanges) {
		SpringApplication application = applicationWithClock(clock, Map.of());
		application.addInitializers(
				context -> Stream.of(beanChanges).forEach(context.getBeanFactory()::addBeanPostProcessor));
		application.addListeners(new LastStep(lastStep));
		return application.run(withDataDir(dataDirectory, argsOfAWebServer(mongoUri)));
	}

	/**
	 * Sends the requests of a test to an application of {@link #runAsAnInstance}, with each filter of the application and
	 * without its web server, as {@code @AutoConfigureMockMvc} does for the application of a test class. Call it 1 time for
	 * each application, because it registers an object there.
	 */
	public static MockMvcTester mvcOf(ConfigurableApplicationContext application) {
		WebApplicationContext web = (WebApplicationContext) application;
		return MockMvcTester.from(web, builder -> {
			new SpringBootMockMvcBuilderCustomizer(web).customize(builder);
			return builder.build();
		});
	}

	private static SpringApplication applicationWithClock(Clock clock, Map<String, String> environmentVariables) {
		SpringApplication application = application(environmentVariables);
		application.addInitializers(context -> ((GenericApplicationContext) context).registerBean("testClock",
				Clock.class, () -> clock, definition -> definition.setPrimary(true)));
		return application;
	}

	private static String[] argsOfAnInstance(Path dataDir, String mongoUri, String... moreArgs) {
		return withDataDir(dataDirectoryOfAnotherInstance(dataDir), argsOfAWebServer(mongoUri, moreArgs));
	}

	private static String[] argsOfAWebServer(String mongoUri, String... moreArgs) {
		List<String> args = new ArrayList<>(List.of(mongoUri(mongoUri), arg("spring.main.web-application-type", "servlet"),
				arg("server.port", "0"), arg("server.address", HttpCalls.SERVER_ADDRESS)));
		args.addAll(List.of(moreArgs));
		return args.toArray(String[]::new);
	}

	/**
	 * Makes a new data directory below {@code dataDir}, with a copy of the master key of {@code dataDir}. 2 core instances of
	 * 1 installation have the same master key, but only 1 process can use a data directory. When {@code dataDir} has no master
	 * key, this method first puts a new one into it.
	 */
	public static Path dataDirectoryOfAnotherInstance(Path dataDir) {
		try {
			Path ofTheInstance = Files.createTempDirectory(dataDir, "instance-");
			Files.copy(CloudStart.withMasterKey(dataDir).resolve(RootKeyResolver.DATA_DIR_FILE_NAME),
					ofTheInstance.resolve(RootKeyResolver.DATA_DIR_FILE_NAME), StandardCopyOption.COPY_ATTRIBUTES);
			return ofTheInstance;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static SpringApplication application(Map<String, String> environmentVariables) {
		var application = new SpringApplication(CoreApplication.class);
		application.setWebApplicationType(WebApplicationType.NONE);
		application.setEnvironment(new FixedVariablesEnvironment(environmentVariables));
		return application;
	}

	private static String[] withDataDir(Path dataDir, String... moreArgs) {
		String[] args = new String[moreArgs.length + 1];
		args[0] = arg(OpenCeliumProperties.DATA_DIR, dataDir.toString());
		System.arraycopy(moreArgs, 0, args, 1, moreArgs.length);
		return args;
	}

	/** {@code --spring.mongodb.uri=<uri>}. */
	public static String mongoUri(String uri) {
		return arg(BootstrapProperties.MONGODB_URI, uri);
	}

	/** {@code --<property>=<value>}, the command line form Spring Boot reads. */
	public static String arg(String property, String value) {
		return "--" + property + "=" + value;
	}

	/** Comes before each bean that waits for the same event. */
	private record LastStep(Runnable step) implements ApplicationListener<ApplicationReadyEvent>, Ordered {

		@Override
		public void onApplicationEvent(ApplicationReadyEvent event) {
			step.run();
		}

		@Override
		public int getOrder() {
			return HIGHEST_PRECEDENCE;
		}

	}

	private static final class FixedVariablesEnvironment extends StandardEnvironment {

		private final Map<String, Object> variables;

		FixedVariablesEnvironment(Map<String, String> variables) {
			this.variables = Map.copyOf(new HashMap<String, Object>(variables));
			getPropertySources().replace(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					new SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, this.variables));
		}

		@Override
		public Map<String, Object> getSystemEnvironment() {
			// The superclass constructor asks before the field is set; the property source is replaced right after.
			return variables != null ? variables : Map.of();
		}

	}

}
