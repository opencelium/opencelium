package io.opencelium.execution;

import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.util.Scanner;
import java.util.Set;
import java.util.regex.Pattern;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaStaticInitializer;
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
 * The build rules of this module: no {@code @Value}; key material only in the package execution.secrets, the second place
 * for it after core.secrets of core; 1 HTTP client; 1 user of Jayway JsonPath; no regular expression of the JDK from a
 * text of a workflow or of an invoker; 1 user of the libraries of the script engine; 1 user of SQLite and of java.sql; 1
 * user of the library of RabbitMQ; and no class that makes the script engine, because only the package core.config.script
 * of core makes it. Each rule passes on the classes of the module and fails on a sample class that breaks it; the report of
 * a failure names the rule and the class.
 */
class BuildRulesTest {

	private static final JavaClasses MODULE = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("io.opencelium.execution");

	static final ArchRule NO_VALUE_ANNOTATION = noClasses().should()
		.dependOnClassesThat()
		.haveFullyQualifiedName("org.springframework.beans.factory.annotation.Value")
		.as("No class uses @Value")
		.allowEmptyShould(true);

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

	static final ArchRule CRYPTOGRAPHY_ONLY_IN_SECRETS = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.secrets..")
		.should()
		.dependOnClassesThat(KEY_MATERIAL)
		.as("Cryptography with key material only in core.secrets and execution.secrets")
		.because("1 building block of the engine opens a job message and decrypts its secrets; ask execution.secrets for the"
				+ " operation");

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

	static final ArchRule ONE_HTTP_CLIENT = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.request..")
		.should()
		.dependOnClassesThat(HTTP_CLIENT)
		.orShould()
		.accessTargetWhere(URL_OF_AN_ADDRESS)
		.as("Only execution.request makes an HTTP client")
		.because("another client sends a request without the check of the accepted addresses, the proxy and the limits;"
				+ " use the request client of execution.request");

	static final ArchRule JSON_PATH_ONLY_IN_PATH = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.path..")
		.should()
		.dependOnClassesThat()
		.resideInAPackage("com.jayway.jsonpath..")
		.as("Jayway JsonPath only in execution.path")
		.because("its filter =~ runs a regular expression without a time limit, and only execution.path refuses it;"
				+ " read the value through execution.path");

	/** The methods of a text that read their argument as a regular expression. */
	private static final Set<String> TEXT_METHODS = Set.of("matches", "replaceAll", "replaceFirst", "split",
			"splitWithDelimiters");

	/**
	 * A regular expression of the JDK whose text can come from a caller. Only a direct call that sets a static field
	 * has a fixed text. A lambda or a method reference in a static field or in an enum constant is a function, and its
	 * caller gives the text.
	 */
	private static final DescribedPredicate<JavaAccess<?>> EXPRESSION_OF_A_CALLER = describe(
			"a regular expression of the JDK outside a static field",
			access -> makesAnExpression(access) && !setsAStaticField(access));

	/** The test fixtures are outside the rule: they are test code, and no text of a workflow reaches them. */
	static final ArchRule FIXED_REGULAR_EXPRESSIONS = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.testsupport..")
		.should()
		.accessTargetWhere(EXPRESSION_OF_A_CALLER)
		.as("Each regular expression of the JDK is a static field")
		.because("a regular expression from a workflow or an invoker can run without an end; keep a fixed one in a"
				+ " static field, and use RE2/J or indexOf for the text of a user");

	static final ArchRule SCRIPT_LIBRARIES_ONLY_IN_QUICKJS = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.script.quickjs..")
		.should()
		.dependOnClassesThat()
		.resideInAnyPackage("io.roastedroot.quickjs4j..", "run.endive..")
		.as("QuickJS4J and Endive only in execution.script.quickjs")
		.because("another class can start a sandbox without the limits of time and memory; use the script engine of"
				+ " execution.script");

	static final ArchRule SQLITE_ONLY_IN_STATE = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.state..")
		.should()
		.dependOnClassesThat()
		.resideInAnyPackage("org.sqlite..", "java.sql..")
		.as("SQLite and java.sql only in execution.state")
		.because("another class can open the working file without its lock, or save a value that is not encrypted; use the"
				+ " working file of execution.state");

	static final ArchRule RABBITMQ_ONLY_IN_AMQP = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.execution.transport.amqp..")
		.should()
		.dependOnClassesThat()
		.resideInAPackage("com.rabbitmq..")
		.as("The library of RabbitMQ only in execution.transport.amqp")
		.because("another class can connect with another TLS check, or with the default login of the library; use the"
				+ " connection of execution.transport.amqp");

	private static final DescribedPredicate<JavaAccess<?>> MAKE_OF_THE_SCRIPT_ENGINE = describe(
			"the make of the script engine with QuickJS",
			access -> access.getTargetOwner().isEquivalentTo(QuickJsScriptEngine.class)
					&& JavaConstructor.CONSTRUCTOR_NAME.equals(access.getName()));

	/** A constructor of the script engine can call another one of its constructors. */
	static final ArchRule SCRIPT_ENGINE_MADE_ONLY_IN_CORE = noClasses().that()
		.doNotHaveFullyQualifiedName(QuickJsScriptEngine.class.getName())
		.should()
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
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideUsesACipher() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, "io.opencelium.buildrules.CipherSample");
	}

	@Test
	void oneHttpClientPassesWhenTheCodeOfTheModuleIsImported() {
		ONE_HTTP_CLIENT.check(MODULE);
	}

	@Test
	void oneHttpClientFailsWhenAClassMakesAClientOfApache() {
		assertFails(ONE_HTTP_CLIENT, "io.opencelium.buildrules.ApacheClientSample");
	}

	@Test
	void oneHttpClientFailsWhenAClassOpensAUrl() {
		assertFails(ONE_HTTP_CLIENT, "io.opencelium.buildrules.UrlStreamSample");
	}

	@Test
	void oneHttpClientFailsWhenAResourceOpensItsUrl() {
		assertFails(ONE_HTTP_CLIENT, "io.opencelium.buildrules.UrlResourceSample");
	}

	@Test
	void oneHttpClientFailsWhenALibraryGetsAUrl() {
		assertFails(ONE_HTTP_CLIENT, "io.opencelium.buildrules.UrlArgumentSample");
	}

	@Test
	void jsonPathOnlyInPathPassesWhenTheCodeOfTheModuleIsImported() {
		JSON_PATH_ONLY_IN_PATH.check(MODULE);
	}

	@Test
	void jsonPathOnlyInPathFailsWhenAClassOutsideReadsAPath() {
		assertFails(JSON_PATH_ONLY_IN_PATH, "io.opencelium.buildrules.JsonPathSample");
	}

	@Test
	void fixedRegularExpressionsPassesWhenTheCodeOfTheModuleIsImported() {
		FIXED_REGULAR_EXPRESSIONS.check(MODULE);
	}

	@Test
	void fixedRegularExpressionsFailsWhenAMethodCompilesATextOfItsCaller() {
		assertFails(FIXED_REGULAR_EXPRESSIONS, "io.opencelium.buildrules.CallerPatternSample");
	}

	@Test
	void fixedRegularExpressionsFailsWhenAMethodSplitsAtATextOfItsCaller() {
		assertFails(FIXED_REGULAR_EXPRESSIONS, "io.opencelium.buildrules.CallerSplitSample");
	}

	@Test
	void fixedRegularExpressionsFailsWhenTheFunctionOfAnEnumConstantSplits() {
		assertFails(FIXED_REGULAR_EXPRESSIONS, "io.opencelium.buildrules.LambdaSplitSample");
	}

	@Test
	void fixedRegularExpressionsFailsWhenAStaticFieldHoldsTheCompiler() {
		assertFails(FIXED_REGULAR_EXPRESSIONS, "io.opencelium.buildrules.ReferencePatternSample");
	}

	@Test
	void fixedRegularExpressionsFailsWhenAScannerReadsTheSeparator() {
		assertFails(FIXED_REGULAR_EXPRESSIONS, "io.opencelium.buildrules.ScannerSample");
	}

	@Test
	void fixedRegularExpressionsPassesWhenTheExpressionIsAStaticField() {
		FIXED_REGULAR_EXPRESSIONS.check(sample("io.opencelium.buildrules.StaticPatternSample"));
	}

	@Test
	void scriptLibrariesOnlyInQuickJsPassesWhenTheCodeOfTheModuleIsImported() {
		SCRIPT_LIBRARIES_ONLY_IN_QUICKJS.check(MODULE);
	}

	@Test
	void scriptLibrariesOnlyInQuickJsFailsWhenAClassOutsideUsesQuickJs4J() {
		assertFails(SCRIPT_LIBRARIES_ONLY_IN_QUICKJS, "io.opencelium.buildrules.QuickJsSample");
	}

	@Test
	void scriptLibrariesOnlyInQuickJsFailsWhenAClassOutsideUsesEndive() {
		assertFails(SCRIPT_LIBRARIES_ONLY_IN_QUICKJS, "io.opencelium.buildrules.EndiveSample");
	}

	@Test
	void scriptLibrariesOnlyInQuickJsFailsWhenAClassNextToTheContractUsesQuickJs4J() {
		assertFails(SCRIPT_LIBRARIES_ONLY_IN_QUICKJS, "io.opencelium.execution.script.SandboxSample");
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
	void scriptEngineMadeOnlyInCoreFailsWhenAClassHasTheConstructorAsAFunction() {
		assertFails(SCRIPT_ENGINE_MADE_ONLY_IN_CORE, "io.opencelium.buildrules.ScriptEngineReferenceSample");
	}

	@Test
	void sqliteOnlyInStatePassesWhenTheCodeOfTheModuleIsImported() {
		SQLITE_ONLY_IN_STATE.check(MODULE);
	}

	@Test
	void sqliteOnlyInStateFailsWhenAClassOutsideOpensADatabase() {
		assertFails(SQLITE_ONLY_IN_STATE, "io.opencelium.buildrules.SqlSample");
	}

	@Test
	void sqliteOnlyInStateFailsWhenAClassOutsideUsesTheLibrary() {
		assertFails(SQLITE_ONLY_IN_STATE, "io.opencelium.buildrules.SqliteSample");
	}

	@Test
	void rabbitMqOnlyInAmqpPassesWhenTheCodeOfTheModuleIsImported() {
		RABBITMQ_ONLY_IN_AMQP.check(MODULE);
	}

	@Test
	void rabbitMqOnlyInAmqpFailsWhenAClassOutsideMakesAConnection() {
		assertFails(RABBITMQ_ONLY_IN_AMQP, "io.opencelium.buildrules.RabbitMqSample");
	}

	@Test
	void rabbitMqOnlyInAmqpFailsWhenAClassNextToTheLocalTransportUsesTheLibrary() {
		assertFails(RABBITMQ_ONLY_IN_AMQP, "io.opencelium.execution.transport.RabbitMqSample");
	}

	/** A scanner reads its separator and its search text as regular expressions. */
	private static boolean makesAnExpression(JavaAccess<?> access) {
		JavaClass owner = access.getTargetOwner();
		return owner.isEquivalentTo(Pattern.class) && Set.of("compile", "matches").contains(access.getName())
				|| owner.isEquivalentTo(String.class) && TEXT_METHODS.contains(access.getName())
				|| owner.isEquivalentTo(Scanner.class);
	}

	private static boolean setsAStaticField(JavaAccess<?> access) {
		return access.getOrigin() instanceof JavaStaticInitializer && access instanceof JavaMethodCall
				&& !access.isDeclaredInLambda();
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
