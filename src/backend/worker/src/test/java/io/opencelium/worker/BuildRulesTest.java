package io.opencelium.worker;

import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.UrlResource;

import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The build rules of this module: no {@code @Value}; no key material, because only the packages core.secrets of core
 * and execution.secrets of the execution module hold key material; no HTTP client, because only the request client of
 * the execution module makes one; no library of the script engine, because only the package execution.script.quickjs
 * uses them; no SQLite and no java.sql, because only the package execution.state uses them; no library of RabbitMQ,
 * because only the package execution.transport.amqp uses it; and no script engine, because only the package
 * core.config.script of core makes it. Each rule passes on the classes of the module and fails on a sample class that
 * breaks it; the report of a failure names the rule and the class.
 */
class BuildRulesTest {

	private static final JavaClasses MODULE = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("io.opencelium.worker");

	static final ArchRule NO_VALUE_ANNOTATION = noClasses().should()
		.dependOnClassesThat()
		.haveFullyQualifiedName("org.springframework.beans.factory.annotation.Value")
		.as("No class uses @Value");

	private static final DescribedPredicate<JavaClass> KEY_MATERIAL = resideInAnyPackage("javax.crypto..",
			"com.nimbusds.jose.crypto..", "com.nimbusds.jose.jwk..", "com.nimbusds.jose.proc..", "com.nimbusds.jwt.proc..",
			"org.springframework.security.crypto.encrypt..")
		.or(assignableTo("com.nimbusds.jose.JWSSigner"))
		.or(assignableTo("com.nimbusds.jose.JWSVerifier"))
		.or(assignableTo("com.nimbusds.jose.JWEEncrypter"))
		.or(assignableTo("com.nimbusds.jose.JWEDecrypter"))
		.or(assignableTo(Key.class))
		.or(equivalentTo(KeyPair.class))
		.or(equivalentTo(KeyFactory.class))
		.or(equivalentTo(KeyPairGenerator.class))
		.or(equivalentTo(KeyStore.class))
		.or(equivalentTo(Signature.class))
		.as("key material: javax.crypto, the JOSE keys, signers, verifiers, encrypters, decrypters and processors, the"
				+ " encryptors of Spring Security, or a key type or the key pair of java.security");

	static final ArchRule CRYPTOGRAPHY_ONLY_IN_SECRETS = noClasses().should()
		.dependOnClassesThat(KEY_MATERIAL)
		.as("Cryptography with key material only in core.secrets and execution.secrets");

	private static final DescribedPredicate<JavaClass> HTTP_CLIENT = resideInAnyPackage("java.net.http..",
			"org.apache.hc.client5..", "org.springframework.http.client..", "org.springframework.web.client..",
			"org.springframework.web.service..")
		.or(equivalentTo(URL.class))
		.or(equivalentTo(UrlResource.class))
		.or(assignableTo(URLConnection.class))
		.as("an HTTP client of the JDK, of Apache or of Spring, or a URL that opens a connection");

	/** A library opens the URL that it gets, so no class makes a URL from an address. */
	private static final DescribedPredicate<JavaAccess<?>> URL_OF_AN_ADDRESS = describe("a URL that opens a connection",
			access -> access.getTargetOwner().isEquivalentTo(URI.class) && "toURL".equals(access.getName()));

	static final ArchRule ONE_HTTP_CLIENT = noClasses().should()
		.dependOnClassesThat(HTTP_CLIENT)
		.orShould()
		.accessTargetWhere(URL_OF_AN_ADDRESS)
		.as("Only execution.request makes an HTTP client")
		.because("another client sends a request without the check of the accepted addresses, the proxy and the limits;"
				+ " use the request client of execution.request");

	static final ArchRule SCRIPT_LIBRARIES_ONLY_IN_QUICKJS = noClasses().should()
		.dependOnClassesThat()
		.resideInAnyPackage("io.roastedroot.quickjs4j..", "run.endive..")
		.as("QuickJS4J and Endive only in execution.script.quickjs")
		.because("another class can start a sandbox without the limits of time and memory; use the script engine of"
				+ " execution.script");

	static final ArchRule SQLITE_ONLY_IN_STATE = noClasses().should()
		.dependOnClassesThat()
		.resideInAnyPackage("org.sqlite..", "java.sql..")
		.as("SQLite and java.sql only in execution.state")
		.because("another class can open the working file without its lock, or save a value that is not encrypted; use the"
				+ " working file of execution.state");

	static final ArchRule RABBITMQ_ONLY_IN_AMQP = noClasses().should()
		.dependOnClassesThat()
		.resideInAPackage("com.rabbitmq..")
		.as("The library of RabbitMQ only in execution.transport.amqp")
		.because("another class can connect with another TLS check, or with the default login of the library; use the"
				+ " connection of execution.transport.amqp");

	private static final DescribedPredicate<JavaAccess<?>> MAKE_OF_THE_SCRIPT_ENGINE = describe(
			"the make of the script engine with QuickJS",
			access -> access.getTargetOwner().isEquivalentTo(QuickJsScriptEngine.class)
					&& JavaConstructor.CONSTRUCTOR_NAME.equals(access.getName()));

	static final ArchRule SCRIPT_ENGINE_MADE_ONLY_IN_CORE = noClasses().should()
		.accessTargetWhere(MAKE_OF_THE_SCRIPT_ENGINE)
		.as("Only core.config.script makes the script engine with QuickJS")
		.because("only core knows the deployment mode, and the cloud mode must have no QuickJS; the caller gives the script"
				+ " engine");

	@Test
	void noValueAnnotationPassesWhenTheCodeOfTheModuleIsImported() {
		NO_VALUE_ANNOTATION.check(MODULE);
	}

	@Test
	void noValueAnnotationFailsWhenAClassUsesValue() {
		assertFails(NO_VALUE_ANNOTATION, "io.opencelium.buildrules.ValueSample");
	}

	@Test
	void cryptographyOnlyInSecretsPassesWhenTheCodeOfTheModuleIsImported() {
		CRYPTOGRAPHY_ONLY_IN_SECRETS.check(MODULE);
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassUsesACipher() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, "io.opencelium.buildrules.CipherSample");
	}

	@Test
	void oneHttpClientPassesWhenTheCodeOfTheModuleIsImported() {
		ONE_HTTP_CLIENT.check(MODULE);
	}

	@Test
	void oneHttpClientFailsWhenAClassMakesAClientOfSpring() {
		assertFails(ONE_HTTP_CLIENT, "io.opencelium.buildrules.SpringClientSample");
	}

	@Test
	void scriptLibrariesOnlyInQuickJsPassesWhenTheCodeOfTheModuleIsImported() {
		SCRIPT_LIBRARIES_ONLY_IN_QUICKJS.check(MODULE);
	}

	/** The compiler of this module does not see the 2 libraries, so the sample is a class of QuickJS4J that uses Endive. */
	@Test
	void scriptLibrariesOnlyInQuickJsFailsWhenAClassUsesALibraryOfTheScriptEngine() {
		assertFails(SCRIPT_LIBRARIES_ONLY_IN_QUICKJS, "io.roastedroot.quickjs4j.core.Engine");
	}

	@Test
	void scriptEngineMadeOnlyInCorePassesWhenTheCodeOfTheModuleIsImported() {
		SCRIPT_ENGINE_MADE_ONLY_IN_CORE.check(MODULE);
	}

	@Test
	void scriptEngineMadeOnlyInCoreFailsWhenAClassMakesTheScriptEngine() {
		assertFails(SCRIPT_ENGINE_MADE_ONLY_IN_CORE, "io.opencelium.buildrules.ScriptEngineSample");
	}

	@Test
	void sqliteOnlyInStatePassesWhenTheCodeOfTheModuleIsImported() {
		SQLITE_ONLY_IN_STATE.check(MODULE);
	}

	@Test
	void sqliteOnlyInStateFailsWhenAClassOpensADatabase() {
		assertFails(SQLITE_ONLY_IN_STATE, "io.opencelium.buildrules.SqlSample");
	}

	@Test
	void rabbitMqOnlyInAmqpPassesWhenTheCodeOfTheModuleIsImported() {
		RABBITMQ_ONLY_IN_AMQP.check(MODULE);
	}

	/** The compiler of this module does not see the library, so the sample is a class of the library. */
	@Test
	void rabbitMqOnlyInAmqpFailsWhenAClassMakesAConnection() {
		assertFails(RABBITMQ_ONLY_IN_AMQP, "com.rabbitmq.client.ConnectionFactory");
	}

	/** The rule fails on the sample, and the report names the rule and the class. */
	private static void assertFails(ArchRule rule, String className) {
		EvaluationResult result = rule.evaluate(sample(className));

		assertTrue(result.hasViolation(), "a violation of the rule");
		String report = result.getFailureReport().toString();
		assertTrue(report.contains(rule.getDescription()) && report.contains(className), report);
	}

	/** The sample class alone; a sample is package-private, so it is loaded by its name. */
	private static JavaClasses sample(String className) {
		try {
			return new ClassFileImporter().importClasses(Class.forName(className));
		}
		catch (ClassNotFoundException ex) {
			throw new IllegalStateException("The sample " + className + " does not exist.", ex);
		}
	}

}
