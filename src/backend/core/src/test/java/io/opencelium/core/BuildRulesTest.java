package io.opencelium.core;

import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.mongodb.client.MongoCluster;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.AbstractClassesTransformer;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ClassesTransformer;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.EvaluationResult;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.UrlResource;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.ExecutableAggregationOperation;
import org.springframework.data.mongodb.core.ExecutableFindOperation;
import org.springframework.data.mongodb.core.ExecutableInsertOperation;
import org.springframework.data.mongodb.core.ExecutableMapReduceOperation;
import org.springframework.data.mongodb.core.ExecutableRemoveOperation;
import org.springframework.data.mongodb.core.ExecutableUpdateOperation;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.convert.ReferenceLoader;
import org.springframework.data.mongodb.core.convert.ReferenceResolver;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.annotation.CurrentSecurityContext;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.access.expression.WebExpressionAuthorizationManager;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import io.opencelium.core.auth.InUserLine;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.StoredSender;
import io.opencelium.core.secrets.keys.DekAccess;
import io.opencelium.core.secrets.keys.DekWrapper;
import io.opencelium.core.secrets.keys.RootKey;
import io.opencelium.execution.script.quickjs.QuickJsScriptEngine;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.conditions.ArchConditions.haveNameMatching;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.all;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The build rules of core: each rule passes on the classes of core, and fails on a sample class that breaks it; the
 * report of a failure names the rule and the class. The samples are in the test package {@code io.opencelium.buildrules}
 * and not in the package of the code that they break: in {@code io.opencelium.core}, the repository scan of Spring
 * Boot would make a bean of the sample repository interface in each full-application test.
 */
class BuildRulesTest {

	private static final JavaClasses CORE = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("io.opencelium.core");

	private static final String SAMPLES = "io.opencelium.buildrules.";

	/** Rule 1: a configuration value is a bootstrap property or a runtime setting, never a field from the yml file. */
	static final ArchRule NO_VALUE_ANNOTATION = noClasses().should()
		.dependOnClassesThat()
		.haveFullyQualifiedName("org.springframework.beans.factory.annotation.Value")
		.as("No class uses @Value");

	/**
	 * The types that hold or give the bytes of a key: those of the JDK and of the libraries, and the root key, the DEK
	 * access and the DEK wrapper of core.secrets.keys, which give the bytes of the root key and of a DEK.
	 */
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
		.or(assignableTo(RootKey.class))
		.or(assignableTo(DekAccess.class))
		.or(assignableTo(DekAccess.DekUse.class))
		.or(assignableTo(DekWrapper.class))
		.as("key material: javax.crypto, the JOSE keys, signers, verifiers, encrypters, decrypters and processors, the"
				+ " encryptors of Spring Security, a key type or the key pair of java.security, or the root key, the"
				+ " DEK access and the DEK wrapper of core.secrets.keys");

	/**
	 * Rule 2: only core.secrets, and execution.secrets of the execution module, hold key material. A password hash and a
	 * random value are no key material.
	 */
	static final ArchRule CRYPTOGRAPHY_ONLY_IN_SECRETS = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.core.secrets..")
		.should()
		.dependOnClassesThat(KEY_MATERIAL)
		.as("Cryptography with key material only in core.secrets and execution.secrets");

	private static final List<String> SECRET_WORDS = List.of("password", "secret", "token", "credential", "apikey",
			"privatekey", "passphrase", "signaturekey", "accesskey");

	private static final String TENANT_DOCUMENT = "io.opencelium.core.tenant.TenantDocument";

	/**
	 * The main code of each module on the classpath: an implementation of an interface of a stored field can be in
	 * another module than core, and the import of core does not hold it.
	 */
	private static final JavaClasses OWN_CODE = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("io.opencelium");

	/**
	 * The fields that MongoDB stores: the instance fields of each {@code @Document} class and of each tenant document,
	 * also without the annotation, of their superclasses, of their subclasses, and of each type of this code base that
	 * they embed, also as an element of a collection, a map or an array. Spring Data stores the fields of the class of
	 * the value, so an interface or an abstract class in a field stores the fields of each of its implementations. A
	 * static field is not stored, for example the constant with the name of a stored field.
	 */
	private static final ClassesTransformer<JavaField> STORED_FIELDS = new AbstractClassesTransformer<>(
			"stored fields") {

		@Override
		public Iterable<JavaField> doTransform(JavaClasses classes) {
			Map<String, JavaClass> stored = new LinkedHashMap<>();
			Deque<JavaClass> open = new ArrayDeque<>();
			classes.stream()
				.filter(type -> type.isAnnotatedWith(Document.class) || type.isAssignableTo(TENANT_DOCUMENT))
				.forEach(open::add);
			while (!open.isEmpty()) {
				JavaClass type = open.pop();
				if (!stored.containsKey(type.getName())) {
					JavaClass withFields = withFields(type);
					stored.put(withFields.getName(), withFields);
					withFields.getRawSuperclass().filter(BuildRulesTest::isOwnCode).ifPresent(open::add);
					subtypes(type).filter(BuildRulesTest::isOwnCode).forEach(open::add);
					storedFields(withFields).forEach(field -> field.getType()
						.getAllInvolvedRawTypes()
						.stream()
						.map(JavaClass::getBaseComponentType)
						.filter(BuildRulesTest::isOwnCode)
						.forEach(open::add));
				}
			}
			return stored.values().stream().flatMap(type -> storedFields(type).stream()).toList();
		}

	};

	private static final DescribedPredicate<JavaField> TEXT_OR_BYTES = describe(
			"hold text or bytes, alone or in a collection, a map, an array or an optional value",
			field -> holdsText(field.getType()));

	private static final DescribedPredicate<JavaField> SECRET_WORD = describe("have a secret word in their name",
			field -> SECRET_WORDS.stream().anyMatch(field.getName().toLowerCase(Locale.ROOT)::contains));

	/** Rule 3: a document keeps a secret only as a secret reference; a hash and an ID hold no secret. */
	static final ArchRule SECRET_FIELDS = all(STORED_FIELDS).that(TEXT_OR_BYTES)
		.and(SECRET_WORD)
		.should(haveNameMatching(".*(Hash|Id)"))
		.as("No plaintext secret-named field in a stored document")
		.allowEmptyShould(true);

	private static final String SETTINGS = "io.opencelium.core.settings.";

	/**
	 * Rule 4: the settings service is the only reader and writer of the settings collection of the installation
	 * settings and of the collection of the tenant settings.
	 */
	static final ArchRule SETTINGS_ONLY_THROUGH_THE_SERVICE = noClasses().that()
		.doNotHaveFullyQualifiedName(SETTINGS + "SettingsService")
		.and()
		.doNotHaveFullyQualifiedName(SETTINGS + "SettingsConfig")
		.and()
		.doNotHaveFullyQualifiedName(SETTINGS + "SettingsRepository")
		.and()
		.doNotHaveFullyQualifiedName(SETTINGS + "TenantSettingsRepository")
		.should()
		.dependOnClassesThat()
		.haveFullyQualifiedName(SETTINGS + "SettingsRepository")
		.orShould()
		.dependOnClassesThat()
		.haveFullyQualifiedName(SETTINGS + "TenantSettingsRepository")
		.as("The settings collections only through the settings service");

	/** The repository of the tenants with a waiting or an open run, which are data of the installation. */
	private static final String RUN_QUEUES = "io.opencelium.core.dispatch.queue.RunQueuesRepository";

	/** The repository of the earliest next time of each tenant, which is data of the installation. */
	private static final String SCHEDULE_TIMES = "io.opencelium.core.trigger.due.ScheduleTimesRepository";

	/** The repository of the tenant of each webhook key, which is data of the installation. */
	private static final String WEBHOOK_TENANTS = "io.opencelium.core.trigger.webhook.WebhookTenantsRepository";

	/** The repository of the worker list, which is data of the installation. */
	private static final String WORKERS = "io.opencelium.core.workers.list.WorkersRepository";

	/**
	 * The classes outside the rule for the tenant documents: the tenant-document access itself, the MongoDB connection,
	 * which reads no document, the classes of the data of the installation, which belongs to no tenant, and the 3
	 * operations of the start that read without a tenant. Each class here keeps only that data: a tenant document that
	 * one of them gets goes through the tenant-document access.
	 */
	private static final Set<String> OUTSIDE_THE_TENANT_RULE = Set.of(
			// the tenant-document access
			"io.opencelium.core.tenant.TenantDocuments",
			// the MongoDB connection: the client, the factory of the clients and the startup ping
			"io.opencelium.core.config.mongo.MongoConfig", "io.opencelium.core.config.mongo.MongoClientFactory",
			"io.opencelium.core.config.mongo.MongoStartupPing",
			// the data of the installation
			"io.opencelium.core.settings.SettingsRepository", "io.opencelium.core.secrets.MongoSecretStorage",
			"io.opencelium.core.secrets.keys.DekAccess", "io.opencelium.core.secrets.keys.JobMessageKeysLoader",
			RUN_QUEUES, SCHEDULE_TIMES, WEBHOOK_TENANTS, WORKERS,
			// the start checks of the root key and the signing-key loader
			"io.opencelium.core.secrets.keys.WrappedDekRepository", "io.opencelium.core.secrets.keys.SigningKeyLoader",
			// the setup wizard with its own MongoDB client, and the admin marker of the completion runner
			"io.opencelium.core.user.store.AdminLookup", "io.opencelium.core.secrets.keys.WrappedDekProbe",
			"io.opencelium.core.setup.steps.AdminMarker", "io.opencelium.core.setup.steps.AdminMarkerRepository");

	private static final DescribedPredicate<JavaClass> NAMED = describe("are named outside the rule",
			type -> OUTSIDE_THE_TENANT_RULE.contains(type.getName().replaceFirst("\\$.*", "")));

	/**
	 * The parts of the secret storage and of the DEK access that keep the secrets and the DEK of a tenant. They are in
	 * the rule: only the parts for the data of the installation are named outside it.
	 */
	private static final List<String> TENANT_PARTS_OF_THE_SECRETS = List.of(
			"io.opencelium.core.secrets.TenantSecretStorage", "io.opencelium.core.secrets.keys.TenantDeks");

	/**
	 * The parts of the secret storage and of the DEK access that keep the data of the installation, and the loader of
	 * the 2 key pairs of the job messages.
	 */
	private static final List<String> INSTALLATION_PARTS_OF_THE_SECRETS = List.of(
			"io.opencelium.core.secrets.MongoSecretStorage", "io.opencelium.core.secrets.keys.DekAccess",
			"io.opencelium.core.secrets.keys.JobMessageKeysLoader");

	/**
	 * The Mongo template, its fluent operations and its bulk operations. A fluent operation is a supertype of the
	 * template, and Spring gives the template bean to a field of that type.
	 */
	private static final DescribedPredicate<JavaClass> TEMPLATE_TYPES = assignableTo(MongoOperations.class)
		.or(assignableTo(ExecutableFindOperation.class))
		.or(assignableTo(ExecutableInsertOperation.class))
		.or(assignableTo(ExecutableUpdateOperation.class))
		.or(assignableTo(ExecutableRemoveOperation.class))
		.or(assignableTo(ExecutableAggregationOperation.class))
		.or(assignableTo(ExecutableMapReduceOperation.class))
		.or(assignableTo(BulkOperations.class));

	/** The template types and the types nested in them, for example the terminating find of a fluent query. */
	private static final DescribedPredicate<JavaClass> TEMPLATE = TEMPLATE_TYPES.or(describe(
			"a type nested in the template", type -> type.getEnclosingClass().filter(TEMPLATE_TYPES).isPresent()));

	/**
	 * A call of a method or a constructor of the template, or a method reference to it; the index operations read and
	 * write no document.
	 */
	private static final DescribedPredicate<JavaAccess<?>> TEMPLATE_ACCESS = describe(
			"a method or a constructor of the Mongo template other than the index operations",
			access -> TEMPLATE.test(access.getTargetOwner()) && !"indexOps".equals(access.getName()));

	private static final DescribedPredicate<JavaClass> DRIVER = assignableTo(MongoCollection.class)
		.or(assignableTo(MongoDatabase.class))
		.or(assignableTo(MongoCluster.class))
		.as("a collection, a database or a client of the MongoDB driver");

	/**
	 * The classes of Spring Data MongoDB that read or write a collection for a class that gives them the template or
	 * the database factory: the repository support, the message listeners of the change streams, GridFS, and the
	 * readers of a referenced document. The database factory itself gives each database of the driver by its name.
	 */
	private static final DescribedPredicate<JavaClass> SPRING_DATA_READERS = resideInAnyPackage(
			"org.springframework.data.mongodb.repository..", "org.springframework.data.mongodb.core.messaging..",
			"org.springframework.data.mongodb.gridfs..")
		.or(assignableTo(ReferenceResolver.class))
		.or(assignableTo(ReferenceLoader.class))
		.or(assignableTo(MongoDatabaseFactory.class))
		.as("a repository, a message listener, GridFS, a reference reader or the database factory of Spring Data"
				+ " MongoDB");

	/**
	 * Rule 5: a repository reads and writes a tenant document only through the tenant-document access. No other class
	 * calls a method or a constructor of the Mongo template other than the index operations, also through a method
	 * reference, uses the MongoDB driver or another reader of Spring Data MongoDB, or is a repository of Spring Data.
	 */
	static final ArchRule TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS = noClasses().that(not(NAMED))
		.should()
		.accessTargetWhere(TEMPLATE_ACCESS)
		.orShould()
		.dependOnClassesThat(DRIVER)
		.orShould()
		.dependOnClassesThat(SPRING_DATA_READERS)
		.orShould()
		.beAssignableTo(Repository.class)
		.orShould()
		.beAnnotatedWith(RepositoryDefinition.class)
		.as("Tenant documents only through the tenant-document access");

	/**
	 * Rule 6: an endpoint method takes each header of the request by its name. Spring writes each argument of the method
	 * to the log at the level TRACE. An argument with all headers, or an entity with the full request, holds the session
	 * JWT of the header {@code Authorization}. No method takes that header or the header {@code Cookie} by its name.
	 */
	static final ArchRule EACH_HEADER_BY_ITS_NAME = noMethods().should(takeAllHeadersOrACredential())
		.as("Each request header by its name");

	/**
	 * The annotations and the expression that hold a role check. A permission rule of core.authz has such an
	 * annotation, and an endpoint has the permission rule.
	 */
	private static final DescribedPredicate<JavaClass> ROLE_CHECKS = resideInAnyPackage(
			"org.springframework.security.access.prepost..", "org.springframework.security.access.annotation..",
			"jakarta.annotation.security..")
		.or(equivalentTo(WebExpressionAuthorizationManager.class));

	/** The methods that give the authorities of a login or examine a role, for a login or for a path. */
	private static final Set<String> ROLE_METHODS = Set.of("getAuthorities", "getAuthority", "isUserInRole", "hasRole",
			"hasAnyRole", "hasAllRoles", "hasAuthority", "hasAnyAuthority", "hasAllAuthorities");

	private static final DescribedPredicate<JavaClass> LOGIN_TYPES = resideInAnyPackage(
			"org.springframework.security..", "jakarta.servlet..", "org.springframework.web.context.request..")
		.or(assignableTo(Authentication.class))
		.or(assignableTo(UserDetails.class))
		.or(assignableTo(GrantedAuthority.class));

	private static final DescribedPredicate<JavaAccess<?>> ROLE_ACCESS = describe(
			"a method that gives the authorities of a login or examines a role",
			access -> ROLE_METHODS.contains(access.getName()) && LOGIN_TYPES.test(access.getTargetOwner()));

	/** An endpoint that lets Spring read the roles of the login into a parameter. */
	private static final DescribedPredicate<JavaClass> ROLES_AS_A_PARAMETER = describe(
			"takes the roles of the login as a parameter",
			type -> type.getMethods().stream().flatMap(method -> method.getParameters().stream())
				.anyMatch(BuildRulesTest::takesRoles));

	private static final DescribedPredicate<JavaClass> SESSION = resideInAPackage("io.opencelium.core.auth.session..")
		.or(equivalentTo(UserPrincipal.class));

	/**
	 * A read of the roles of the sender of a request. The session is outside this part: it writes the roles into the
	 * session JWT and shows them to their own OpenCelium user, and it decides nothing with them.
	 */
	private static final DescribedPredicate<JavaAccess<?>> ROLES_OF_THE_SENDER = describe(
			"the roles of the sender of a request",
			access -> "roles".equals(access.getName())
					&& (access.getTargetOwner().isEquivalentTo(UserPrincipal.class)
							|| access.getTargetOwner().isEquivalentTo(StoredSender.class))
					&& !SESSION.test(access.getOriginOwner()));

	/**
	 * Rule 7: the access control is the only place that examines a role of the sender of a request. An endpoint names a
	 * permission rule of core.authz, and no security filter chain has a role check for a path. The roles of a stored
	 * OpenCelium user are outside the rule: the user management reads and changes them.
	 */
	static final ArchRule ROLES_ONLY_IN_AUTHZ = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.core.authz..")
		.should()
		.dependOnClassesThat(ROLE_CHECKS)
		.orShould()
		.accessTargetWhere(ROLE_ACCESS)
		.orShould()
		.accessTargetWhere(ROLES_OF_THE_SENDER)
		.orShould(ArchCondition.from(ROLES_AS_A_PARAMETER))
		.as("Only core.authz examines a role of the sender")
		.because("a role check in another place does not follow a change of the permission rules; put a rule annotation"
				+ " of core.authz on the endpoint, for example @MemberOnly");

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

	/** A JWT decoder that makes an HTTP client of its own to get the public keys. */
	private static final DescribedPredicate<JavaAccess<?>> DECODER_WITH_A_CLIENT = describe(
			"a JWT decoder that gets the public keys",
			access -> access.getTargetOwner().isEquivalentTo(JwtDecoders.class)
					|| access.getTargetOwner().isEquivalentTo(NimbusJwtDecoder.class)
							&& Set.of("withJwkSetUri", "withIssuerLocation").contains(access.getName()));

	/**
	 * Rule 8: core sends a request to the system of a connector only through the request client of the execution
	 * module. The OIDC client is outside the rule: it calls the identity provider of a setting, not the system of a
	 * connector.
	 */
	static final ArchRule ONE_HTTP_CLIENT = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.core.auth.oidc..")
		.should()
		.dependOnClassesThat(HTTP_CLIENT)
		.orShould()
		.accessTargetWhere(URL_OF_AN_ADDRESS)
		.orShould()
		.accessTargetWhere(DECODER_WITH_A_CLIENT)
		.as("Only execution.request and core.auth.oidc make an HTTP client")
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

	static final ArchRule SCRIPT_ENGINE_MADE_ONLY_IN_CONFIG = noClasses().that()
		.resideOutsideOfPackage("io.opencelium.core.config.script..")
		.should()
		.accessTargetWhere(MAKE_OF_THE_SCRIPT_ENGINE)
		.as("Only core.config.script makes the script engine with QuickJS")
		.because("the cloud mode must have no QuickJS, because a tenant must not get a path to the secrets of another tenant;"
				+ " use the script engine of the installation");

	/**
	 * The endpoints of the workflows and of the invokers that wait in no line. They load no full workflow and no full
	 * invoker, or another limit holds.
	 */
	private static final Set<String> OUTSIDE_THE_LINES = Set.of(
			"io.opencelium.core.workflow.store.WorkflowController.delete",
			"io.opencelium.core.workflow.access.WorkflowAccessController.read",
			"io.opencelium.core.workflow.access.WorkflowAccessController.share",
			"io.opencelium.core.invoker.edit.InvokerEditController.delete",
			"io.opencelium.core.invoker.edit.InvokerEditController.deleteList",
			"io.opencelium.core.invoker.access.InvokerAccessController.read",
			"io.opencelium.core.invoker.access.InvokerAccessController.share",
			// loads a workflow, but only a few starts run at the same time in the installation
			"io.opencelium.core.trigger.request.RunStartController.start");

	private static final DescribedPredicate<JavaMethod> WORKFLOW_OR_INVOKER_ENDPOINT = describe(
			"are an endpoint of the workflows or of the invokers", BuildRulesTest::isWorkflowOrInvokerEndpoint);

	/**
	 * An open response keeps its workflow or its invoker in memory, which can be many megabytes. An endpoint without the
	 * line lets 1 OpenCelium user fill the memory of core.
	 */
	static final ArchRule EACH_LARGE_RESOURCE_IN_A_LINE = methods().that(WORKFLOW_OR_INVOKER_ENDPOINT)
		.should()
		.beAnnotatedWith(InUserLine.class)
		.as("Each endpoint of the workflows and of the invokers in a line")
		.because("1 user with many open responses can fill the memory of core; put @InUserLine on the endpoint, or name it"
				+ " in this test when it loads no full workflow and no full invoker");

	@Test
	void noValueAnnotationPassesWhenTheCodeOfCoreIsImported() {
		NO_VALUE_ANNOTATION.check(CORE);
	}

	@Test
	void noValueAnnotationFailsWhenAClassUsesValue() {
		assertFails(NO_VALUE_ANNOTATION, SAMPLES + "ValueSample");
	}

	@Test
	void cryptographyOnlyInSecretsPassesWhenTheCodeOfCoreIsImported() {
		CRYPTOGRAPHY_ONLY_IN_SECRETS.check(CORE);
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideUsesACipher() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "CipherSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideUsesAKeyType() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "KeyTypeSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideHoldsAKeyPair() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "KeyPairSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideSignsWithAJoseSigner() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "JoseSignerSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideUsesAnEncryptorOfSpringSecurity() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "EncryptorSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideUsesTheDekAccess() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "DekAccessSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideImplementsAnOperationWithADek() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "DekUseSample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideUsesTheRootKey() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "RootKeySample");
	}

	@Test
	void cryptographyOnlyInSecretsFailsWhenAClassOutsideMakesADekWrapper() {
		assertFails(CRYPTOGRAPHY_ONLY_IN_SECRETS, SAMPLES + "DekWrapperSample");
	}

	@Test
	void cryptographyOnlyInSecretsPassesWhenAClassOutsideHashesAPassword() {
		CRYPTOGRAPHY_ONLY_IN_SECRETS.check(sample(SAMPLES + "PasswordHashSample"));
	}

	@Test
	void secretFieldsPassWhenTheCodeOfCoreIsImported() {
		SECRET_FIELDS.check(CORE);
	}

	@Test
	void secretFieldsFailWhenADocumentHasAPasswordText() {
		assertFails(SECRET_FIELDS, SAMPLES + "PasswordTextDocument");
	}

	@Test
	void secretFieldsFailWhenAnEmbeddedTypeHasAPasswordText() {
		assertFails(SECRET_FIELDS, SAMPLES + "EmbeddedPasswordDocument", SAMPLES + "EmbeddedPasswordDocument$Login");
	}

	@Test
	void secretFieldsFailWhenATypeEmbeddedInAnEmbeddedTypeHasAPasswordText() {
		assertFails(SECRET_FIELDS, SAMPLES + "DeepPasswordDocument", SAMPLES + "DeepPasswordDocument$Login");
	}

	@Test
	void secretFieldsFailWhenADocumentHasAMapOfCredentials() {
		assertFails(SECRET_FIELDS, SAMPLES + "CredentialMapDocument");
	}

	@Test
	void secretFieldsFailWhenATenantDocumentWithoutTheAnnotationHasAPasswordText() {
		assertFails(SECRET_FIELDS, SAMPLES + "UnannotatedTenantDocument");
	}

	@Test
	void secretFieldsFailWhenADocumentInheritsAPasswordText() {
		assertFails(SECRET_FIELDS, SAMPLES + "InheritedPasswordDocument", SAMPLES + "PasswordBase");
	}

	@Test
	void secretFieldsFailWhenAnImplementationOfAStoredInterfaceHasAPasswordText() {
		assertFails(SECRET_FIELDS, SAMPLES + "SealedCredentialDocument", SAMPLES + "SealedCredentialDocument$Basic");
	}

	@Test
	void secretFieldsFailWhenADocumentHasASignatureKeyText() {
		assertFails(SECRET_FIELDS, SAMPLES + "SignatureKeyTextDocument");
	}

	@Test
	void secretFieldsFailWhenADocumentHasAnAccessKeyText() {
		assertFails(SECRET_FIELDS, SAMPLES + "AccessKeyTextDocument");
	}

	@Test
	void secretFieldsPassWhenTheFieldIsAPasswordHash() {
		SECRET_FIELDS.check(sample(SAMPLES + "PasswordHashDocument"));
	}

	@Test
	void secretFieldsPassWhenTheFieldIsABoolean() {
		SECRET_FIELDS.check(sample(SAMPLES + "PasswordMarkDocument"));
	}

	@Test
	void secretFieldsPassWhenTheFieldIsASecretReference() {
		SECRET_FIELDS.check(sample(SAMPLES + "SecretReferenceDocument"));
	}

	@Test
	void settingsOnlyThroughTheServicePassesWhenTheCodeOfCoreIsImported() {
		SETTINGS_ONLY_THROUGH_THE_SERVICE.check(CORE);
	}

	@Test
	void settingsOnlyThroughTheServiceFailsWhenAnotherClassUsesTheSettingsRepository() {
		assertFails(SETTINGS_ONLY_THROUGH_THE_SERVICE, SETTINGS + "SettingsRepositoryUserSample");
	}

	@Test
	void settingsOnlyThroughTheServiceFailsWhenAnotherClassUsesTheTenantSettingsRepository() {
		assertFails(SETTINGS_ONLY_THROUGH_THE_SERVICE, SETTINGS + "TenantSettingsRepositoryUserSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessPassesWhenTheCodeOfCoreIsImported() {
		TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS.check(CORE);
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessExaminesTheTenantPartsOfTheSecretsWhenTheCodeOfCoreIsImported() {
		for (String tenantPart : TENANT_PARTS_OF_THE_SECRETS) {
			assertThat(CORE.contain(tenantPart)).as("%s in the code of core", tenantPart).isTrue();
			assertThat(NAMED.test(CORE.get(tenantPart))).as("%s named outside the rule", tenantPart).isFalse();
		}
		for (String installationPart : INSTALLATION_PARTS_OF_THE_SECRETS) {
			assertThat(NAMED.test(CORE.get(installationPart))).as("%s named outside the rule", installationPart)
				.isTrue();
		}
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessNamesOnlyTheRepositoryOfTheRunQueuesWhenTheCodeOfTheQueueIsImported() {
		assertThat(CORE.contain(RUN_QUEUES)).as("the repository in the code of core").isTrue();
		assertThat(CORE).filteredOn(type -> type.getPackageName().equals("io.opencelium.core.dispatch.queue"))
			.filteredOn(NAMED)
			.extracting(JavaClass::getName)
			.as("the classes of the queue outside the rule")
			.containsExactly(RUN_QUEUES);
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessNamesOnly2RepositoriesWhenTheCodeOfTheTriggersIsImported() {
		assertThat(CORE.contain(SCHEDULE_TIMES)).as("the repository of the times in the code of core").isTrue();
		assertThat(CORE.contain(WEBHOOK_TENANTS)).as("the repository of the webhook keys in the code of core").isTrue();
		assertThat(CORE).filteredOn(type -> type.getPackageName().startsWith("io.opencelium.core.trigger"))
			.filteredOn(NAMED)
			.extracting(JavaClass::getName)
			.as("the classes of the triggers outside the rule")
			.containsExactlyInAnyOrder(SCHEDULE_TIMES, WEBHOOK_TENANTS);
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessNamesOnlyTheRepositoryOfTheListWhenTheCodeOfTheWorkersIsImported() {
		assertThat(CORE.contain(WORKERS)).as("the repository in the code of core").isTrue();
		assertThat(CORE).filteredOn(type -> type.getPackageName().startsWith("io.opencelium.core.workers"))
			.filteredOn(NAMED)
			.extracting(JavaClass::getName)
			.as("the classes of the workers outside the rule")
			.containsExactly(WORKERS);
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassCallsAReadOfTheTemplate() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "TemplateReadSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassUsesACollectionOfTheDriver() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "DriverCollectionSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassReadsTheChangesOfADatabase() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "ChangeStreamSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassWritesThroughTheClient() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "ClientBulkWriteSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassReadsThroughTheFluentTemplate() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "FluentTemplateSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassSavesThroughAMethodReference() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "MethodReferenceSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassWritesThroughTheBulkOperations() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "BulkOperationsSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassCompletesTheFluentQueryOfAnotherClass() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "FluentQuerySample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassReadsThroughTheRepositorySupport() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "RepositorySupportSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassStartsAMessageListener() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "MessageListenerSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassReadsThroughGridFs() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "GridFsSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassFetchesAReferencedDocument() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "ReferenceResolverSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassLoadsReferencedDocuments() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "ReferenceLoaderSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenAClassOpensADatabaseOfTheFactory() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "DatabaseFactorySample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenARepositoryInterfaceIsNotNamed() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "UnnamedRepository");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessFailsWhenARepositoryDefinitionIsNotNamed() {
		assertFails(TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS, SAMPLES + "RepositoryDefinitionSample");
	}

	@Test
	void tenantDocumentsOnlyThroughTheAccessPassesWhenAClassMakesAnIndex() {
		TENANT_DOCUMENTS_ONLY_THROUGH_THE_ACCESS.check(sample(SAMPLES + "IndexSample"));
	}

	@Test
	void eachHeaderByItsNamePassesWhenTheCodeOfCoreIsImported() {
		EACH_HEADER_BY_ITS_NAME.check(CORE);
	}

	@Test
	void eachHeaderByItsNameFailsWhenAnEndpointTakesAllHeaders() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "AllHeadersSample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAnEndpointTakesAMapOfTheHeaders() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "HeaderMapSample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAnArgumentWithAllHeadersHasAName() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "NamedAllHeadersSample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAMapOfTheHeadersHasAName() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "NamedHeaderMapSample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAnEndpointTakesAHeaderWithACredential() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "CredentialHeaderSample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAnEndpointTakesTheCookies() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "CookieHeaderSample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAMethodBeforeAnEndpointTakesTheFullRequest() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "ModelAttributeEntitySample");
	}

	@Test
	void eachHeaderByItsNameFailsWhenAnEndpointTakesTheFullRequest() {
		assertFails(EACH_HEADER_BY_ITS_NAME, SAMPLES + "RequestEntitySample");
	}

	@Test
	void eachHeaderByItsNamePassesWhenAnEndpointNamesItsHeaders() {
		EACH_HEADER_BY_ITS_NAME.check(sample(SAMPLES + "NamedHeaderSample"));
	}

	@Test
	void rolesOnlyInAuthzPassesWhenTheCodeOfCoreIsImported() {
		ROLES_ONLY_IN_AUTHZ.check(CORE);
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAClassOutsideReadsTheRolesOfThePrincipal() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "PrincipalRolesSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAClassOutsideReadsTheRolesOfTheStoredSender() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "StoredSenderRolesSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAClassOutsideReadsTheAuthoritiesOfALogin() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "AuthoritiesSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAnEndpointHasARoleCheck() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "RoleAnnotationSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAFilterChainHasARoleCheckForAPath() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "PathRoleSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAnEndpointAsksTheWebRequestForARole() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "WebRequestRoleSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenTheRoleCheckOfAPathIsAnExpression() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "PathExpressionSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAnEndpointTakesTheRolesOfThePrincipal() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "PrincipalExpressionSample");
	}

	@Test
	void rolesOnlyInAuthzFailsWhenAnEndpointTakesTheAuthoritiesOfTheContext() {
		assertFails(ROLES_ONLY_IN_AUTHZ, SAMPLES + "ContextExpressionSample");
	}

	@Test
	void rolesOnlyInAuthzPassesWhenAnEndpointNamesAPermissionRule() {
		ROLES_ONLY_IN_AUTHZ.check(sample(SAMPLES + "PermissionRuleSample"));
	}

	@Test
	void oneHttpClientPassesWhenTheCodeOfCoreIsImported() {
		ONE_HTTP_CLIENT.check(CORE);
	}

	@Test
	void oneHttpClientFailsWhenAClassMakesAClientOfTheJdk() {
		assertFails(ONE_HTTP_CLIENT, SAMPLES + "JdkClientSample");
	}

	@Test
	void oneHttpClientFailsWhenAClassMakesAClientOfSpring() {
		assertFails(ONE_HTTP_CLIENT, SAMPLES + "SpringClientSample");
	}

	@Test
	void oneHttpClientFailsWhenAJwtDecoderGetsThePublicKeys() {
		assertFails(ONE_HTTP_CLIENT, SAMPLES + "JwksClientSample");
	}

	@Test
	void oneHttpClientFailsWhenAResourceOpensItsUrl() {
		assertFails(ONE_HTTP_CLIENT, SAMPLES + "UrlResourceSample");
	}

	@Test
	void oneHttpClientFailsWhenALibraryGetsAUrl() {
		assertFails(ONE_HTTP_CLIENT, SAMPLES + "UrlArgumentSample");
	}

	@Test
	void oneHttpClientFailsWhenAClassOpensAUrl() {
		assertFails(ONE_HTTP_CLIENT, SAMPLES + "UrlStreamSample");
	}

	@Test
	void scriptLibrariesOnlyInQuickJsPassesWhenTheCodeOfCoreIsImported() {
		SCRIPT_LIBRARIES_ONLY_IN_QUICKJS.check(CORE);
	}

	/** The compiler of core does not see the 2 libraries, so the sample is a class of QuickJS4J that uses Endive. */
	@Test
	void scriptLibrariesOnlyInQuickJsFailsWhenAClassUsesALibraryOfTheScriptEngine() {
		assertFails(SCRIPT_LIBRARIES_ONLY_IN_QUICKJS, "io.roastedroot.quickjs4j.core.Engine");
	}

	@Test
	void scriptEngineMadeOnlyInConfigPassesWhenTheCodeOfCoreIsImported() {
		SCRIPT_ENGINE_MADE_ONLY_IN_CONFIG.check(CORE);
	}

	@Test
	void scriptEngineMadeOnlyInConfigFailsWhenAClassOutsideMakesTheScriptEngine() {
		assertFails(SCRIPT_ENGINE_MADE_ONLY_IN_CONFIG, SAMPLES + "ScriptEngineSample");
	}

	@Test
	void eachLargeResourceInALinePassesWhenTheCodeOfCoreIsImported() {
		EACH_LARGE_RESOURCE_IN_A_LINE.check(CORE);
	}

	@Test
	void eachLargeResourceInALineFailsWhenAnEndpointOfTheWorkflowsHasNoLine() {
		assertFails(EACH_LARGE_RESOURCE_IN_A_LINE, SAMPLES + "WorkflowEndpointSample");
	}

	@Test
	void eachLargeResourceInALineFailsWhenAnEndpointOfTheInvokersHasNoLine() {
		assertFails(EACH_LARGE_RESOURCE_IN_A_LINE, SAMPLES + "InvokerEndpointSample");
	}

	/**
	 * The type of a parameter with {@code @RequestHeader} decides, and not its name: Spring gives a map and
	 * {@code HttpHeaders} all headers, also when the annotation has a name.
	 */
	private static ArchCondition<JavaMethod> takeAllHeadersOrACredential() {
		return new ArchCondition<>("take all headers of the request or a header with a credential") {

			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				for (JavaParameter parameter : method.getParameters()) {
					JavaClass type = parameter.getRawType();
					boolean headers = parameter.tryGetAnnotationOfType(RequestHeader.class)
						.map(header -> type.isAssignableTo(Map.class) || type.isAssignableTo(HttpHeaders.class)
								|| isCredentialHeader(header.name()) || isCredentialHeader(header.value()))
						.orElse(false);
					boolean fullRequest = type.isAssignableTo(HttpEntity.class)
							&& (method.isMetaAnnotatedWith(RequestMapping.class)
									|| method.isMetaAnnotatedWith(ModelAttribute.class));
					events.add(new SimpleConditionEvent(method, headers || fullRequest,
							parameter.getDescription() + " of " + method.getFullName()));
				}
			}

		};
	}

	private static boolean isCredentialHeader(String name) {
		return HttpHeaders.AUTHORIZATION.equalsIgnoreCase(name) || HttpHeaders.COOKIE.equalsIgnoreCase(name);
	}

	private static boolean takesRoles(JavaParameter parameter) {
		return Stream.concat(
				parameter.tryGetAnnotationOfType(AuthenticationPrincipal.class).map(AuthenticationPrincipal::expression)
					.stream(),
				parameter.tryGetAnnotationOfType(CurrentSecurityContext.class).map(CurrentSecurityContext::expression)
					.stream())
			.map(expression -> expression.toLowerCase(Locale.ROOT))
			.anyMatch(expression -> expression.contains("roles") || expression.contains("authorities"));
	}

	private static boolean isWorkflowOrInvokerEndpoint(JavaMethod method) {
		boolean path = method.getAnnotations()
			.stream()
			.filter(annotation -> annotation.getRawType().isEquivalentTo(RequestMapping.class)
					|| annotation.getRawType().isMetaAnnotatedWith(RequestMapping.class))
			.flatMap(annotation -> Stream.of("value", "path").flatMap(name -> annotation.get(name).stream()))
			.flatMap(paths -> Stream.of((Object[]) paths))
			.map(String::valueOf)
			.anyMatch(text -> text.matches("/api/(workflows|invokers)(/.*)?"));
		return path && !OUTSIDE_THE_LINES.contains(method.getOwner().getName() + "." + method.getName());
	}

	@Test
	void sqliteOnlyInStatePassesWhenTheCodeOfCoreIsImported() {
		SQLITE_ONLY_IN_STATE.check(CORE);
	}

	@Test
	void sqliteOnlyInStateFailsWhenAClassOpensADatabase() {
		assertFails(SQLITE_ONLY_IN_STATE, "io.opencelium.buildrules.SqlSample");
	}

	@Test
	void rabbitMqOnlyInAmqpPassesWhenTheCodeOfCoreIsImported() {
		RABBITMQ_ONLY_IN_AMQP.check(CORE);
	}

	/** The compiler of core does not see the library, so the sample is a class of the library. */
	@Test
	void rabbitMqOnlyInAmqpFailsWhenAClassMakesAConnection() {
		assertFails(RABBITMQ_ONLY_IN_AMQP, "com.rabbitmq.client.ConnectionFactory");
	}

	/** The rule fails on the sample, and the report names the rule and the class. */
	private static void assertFails(ArchRule rule, String className) {
		assertFails(rule, className, className);
	}

	/**
	 * The rule fails on the sample, and the report names the rule and the class that breaks it, which can be another
	 * class than the sample, for example the superclass that declares a stored field.
	 */
	private static void assertFails(ArchRule rule, String className, String reportedClassName) {
		EvaluationResult result = rule.evaluate(sample(className));

		assertThat(result.hasViolation()).as("a violation of the rule").isTrue();
		assertThat(result.getFailureReport().toString()).contains(rule.getDescription()).contains(reportedClassName);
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

	/** A type of this code base, which a document can embed; a type of the JDK or of a library is not examined. */
	private static boolean isOwnCode(JavaClass type) {
		return type.getPackageName().startsWith("io.opencelium.");
	}

	/**
	 * The type with its fields. An import resolves the types of the fields of an imported class, but a type further
	 * down stays a stub without fields, for example the type of a field of an embedded type of another package. Such a
	 * type is imported from its class file here, without the initialization of the class.
	 */
	private static JavaClass withFields(JavaClass type) {
		if (type.isFullyImported()) {
			return type;
		}
		try {
			return new ClassFileImporter()
				.importClass(Class.forName(type.getName(), false, BuildRulesTest.class.getClassLoader()));
		}
		catch (ClassNotFoundException ex) {
			throw new IllegalStateException("The stored type " + type.getName() + " is not on the classpath.", ex);
		}
	}

	/**
	 * The subclasses and the implementations of a stored type: those of the import that holds the type, and those of
	 * the main code of each module, for an implementation in another module than the type.
	 */
	private static Stream<JavaClass> subtypes(JavaClass type) {
		Stream<JavaClass> ownCode = OWN_CODE.contain(type.getName())
				? OWN_CODE.get(type.getName()).getAllSubclasses().stream() : Stream.empty();
		return Stream.concat(type.getAllSubclasses().stream(), ownCode);
	}

	/** The fields that MongoDB stores for the type: neither a static field nor a field that the compiler adds. */
	private static List<JavaField> storedFields(JavaClass type) {
		return type.getFields()
			.stream()
			.filter(field -> !field.getModifiers().contains(JavaModifier.STATIC)
					&& !field.getModifiers().contains(JavaModifier.SYNTHETIC))
			.toList();
	}

	/** Text or bytes, or a collection, an optional value or an array of them, or a map with them as values. */
	private static boolean holdsText(JavaType type) {
		JavaClass raw = type.toErasure();
		if (raw.isEquivalentTo(String.class) || raw.isEquivalentTo(char[].class) || raw.isEquivalentTo(byte[].class)) {
			return true;
		}
		if (raw.isArray()) {
			return holdsText(raw.getComponentType());
		}
		if (type instanceof JavaParameterizedType parameterized) {
			List<JavaType> arguments = parameterized.getActualTypeArguments();
			if (raw.isAssignableTo(Map.class) && arguments.size() == 2) {
				return holdsText(arguments.get(1));
			}
			if ((raw.isAssignableTo(Collection.class) || raw.isEquivalentTo(Optional.class)) && arguments.size() == 1) {
				return holdsText(arguments.get(0));
			}
		}
		return false;
	}

}
