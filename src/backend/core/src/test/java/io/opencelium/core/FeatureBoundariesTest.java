package io.opencelium.core;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.modulith.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.JavaPackage;
import org.springframework.modulith.core.NamedInterface;

import io.opencelium.core.dispatch.RunStartsForTriggers;
import io.opencelium.core.workflow.WorkflowsForRuns;
import io.opencelium.core.workflow.WorkflowsForTriggers;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The boundaries of the feature packages of core. A feature package is a package directly under
 * {@code io.opencelium.core}. Its {@code package-info.java} names each other feature that it can use. A sub-package is
 * private to its feature, unless the sub-package or a type in it has a name of its own, which another feature must
 * also name. Inside each feature, the packages also make no dependency cycle.
 */
class FeatureBoundariesTest {

	private static final ApplicationModules FEATURES = ApplicationModules.of(CoreApplication.class);

	/** The feature that holds the keys, and the start of each of its names in the list of another feature. */
	private static final String SECRETS = "secrets";

	private static final String SECRETS_NAME = SECRETS + "::";

	/** Each name that opens types of the secrets, and the 1 feature that can have that name in its list. */
	private static final Map<String, String> KEY_GROUPS = Map.of("token-signature", "auth", "root-key", "setup",
			"job-message", "dispatch", "start-data", "dispatch", "call-signature", "trigger", "core-public-key",
			"workers");

	private static final String INVOKERS = "invoker";

	/** The name that opens each name of a feature in the list of another feature. */
	private static final String EACH_NAME = "*";

	private static final String CONNECTORS = "connector";

	private static final String WORKFLOWS = "workflow";

	private static final String GLOBAL_VARIABLES = "variables";

	/** The feature that starts the runs. */
	private static final String DISPATCHER = "dispatch";

	private static final String TRIGGERS = "trigger";

	/**
	 * Each name that opens types of the invokers, and the 1 feature that can have that name in its list: the items of
	 * the config of an invoker, the contract that gives the invoker keys in use, and the old names of the operations.
	 */
	private static final Map<String, String> INVOKER_GROUPS = Map.of("connectors", CONNECTORS, "in-use", CONNECTORS,
			"legacy-names", WORKFLOWS);

	/**
	 * Each name that opens types of the connectors, and the 1 feature that can have that name in its list: the operation
	 * that gives the connectors that an OpenCelium user can use in a node of a workflow, and the operation that examines
	 * the connectors of a run for the owner of the workflow.
	 */
	private static final Map<String, String> CONNECTOR_GROUPS = Map.of("workflows", WORKFLOWS, "runs", DISPATCHER);

	/**
	 * Each name that opens types of the global variables, and the 1 feature that can have that name in its list: the
	 * operation that gives the facts of the global variables that a node of a workflow names, the 2 contracts that give
	 * the workflows that use a global variable and the access to a workflow, the operation that examines the global
	 * variables of a run for the owner of the workflow, and the operations that give the values for the references of a
	 * connector, together with the 2 contracts for the connectors that use a global variable and for a new value.
	 */
	private static final Map<String, String> GLOBAL_VARIABLE_GROUPS = Map.of("workflows", WORKFLOWS, "in-use",
			WORKFLOWS, "runs", DISPATCHER, "connectors", CONNECTORS);

	/**
	 * Each name that opens types of the workflows, and the 1 feature that can have that name in its list. An operation of
	 * a run or of a trigger can read a workflow without an access level, so no other feature can use it.
	 */
	private static final Map<String, String> WORKFLOW_GROUPS = Map.of("runs", DISPATCHER, "triggers", TRIGGERS);

	/**
	 * Each name that opens types of the feature that starts the runs, and the 1 feature that can have that name in its
	 * list. The start by a trigger examines no OpenCelium user, so no other feature can use it.
	 */
	private static final Map<String, String> DISPATCHER_GROUPS = Map.of("triggers", TRIGGERS);

	/** Each package is 1 slice: the package of the feature itself, and each package under it. */
	private static final SliceAssignment EACH_PACKAGE = new SliceAssignment() {

		@Override
		public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
			return SliceIdentifier.of(javaClass.getPackageName());
		}

		@Override
		public String getDescription() {
			return "the packages of the feature";
		}

	};

	/**
	 * The features make no dependency cycle, no feature uses a private sub-package of another feature, and no feature
	 * uses a feature that its list does not name. The report of a failure names the classes.
	 */
	@Test
	void featuresKeepTheirBoundariesWhenTheCodeOfCoreIsExamined() {
		FEATURES.verify();
	}

	/**
	 * A feature without a list can use each other feature. An open feature shows each of its sub-packages and is not
	 * part of the search for a dependency cycle. The boundaries would not hold for either of them.
	 */
	@Test
	void eachFeatureIsClosedAndListsTheFeaturesThatItCanUse() {
		List<String> withoutBoundary = FEATURES.stream()
			.filter(feature -> feature.isOpen()
					|| allowedBy(feature.getBasePackage()).contains(ApplicationModule.OPEN_TOKEN))
			.map(feature -> feature.getIdentifier().toString())
			.toList();

		assertThat(FEATURES.stream()).as("the features of core").isNotEmpty();
		assertThat(withoutBoundary).as("features that are open or have no list in their package-info.java").isEmpty();
	}

	/** The secrets have no other name, so no second name can open the same types to another feature. */
	@Test
	void onlyOneFeatureNamesEachGroupOfKeyTypes() {
		List<String> names = FEATURES.getModuleByName(SECRETS).orElseThrow().getNamedInterfaces().stream()
			.filter(NamedInterface::isNamed)
			.map(NamedInterface::getName)
			.toList();
		List<String> wrong = FEATURES.stream()
			.flatMap(feature -> allowedBy(feature.getBasePackage()).stream()
				.map(name -> name.replace(" ", ""))
				.filter(name -> !canName(feature.getIdentifier().toString(), name))
				.map(name -> feature.getIdentifier() + " names " + name))
			.toList();

		assertThat(names).as("the names that open types of the secrets").containsExactlyInAnyOrderElementsOf(
				KEY_GROUPS.keySet());
		assertThat(wrong).as("features that name a group of key types of another feature").isEmpty();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "trigger, true", "dispatch, false", "workflow, false", "connector, false", "auth, false" })
	void onlyTheTriggersCanNameTheComparisonOfTheSignatureOfACall(String feature, boolean permitted) {
		assertThat(canName(feature, "secrets::call-signature")).isEqualTo(permitted);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource({ "workers, true", "dispatch, false", "trigger, false", "auth, false" })
	void onlyTheWorkersCanNameThePublicKeyOfCore(String feature, boolean permitted) {
		assertThat(canName(feature, "secrets::core-public-key")).isEqualTo(permitted);
	}

	/**
	 * The invokers have no other name, so no other name can open the same types to another feature. No feature has
	 * {@code invoker::*} in its list, because the 3 names belong to 2 features.
	 */
	@Test
	void onlyTheFeatureOfAGroupNamesTheInvokerTypesForAConnectorAndForAnOldTemplateFile() {
		assertOnlyTheFeatureOfAGroupNamesIt(INVOKERS, INVOKER_GROUPS);
	}

	@ParameterizedTest(name = "{0} names {1}: {2}")
	@CsvSource({ "workflow, invoker::legacy-names, true", "workflow, invoker::connectors, false",
			"workflow, invoker::*, false", "connector, invoker::legacy-names, false",
			"dispatch, invoker::legacy-names, false" })
	void onlyTheWorkflowsCanNameTheOldNamesOfTheOperations(String feature, String name, boolean permitted) {
		assertThat(canNameTypesOf(INVOKERS, INVOKER_GROUPS, feature, name)).isEqualTo(permitted);
	}

	/**
	 * The connectors open the operation for the nodes of a workflow to the workflows only, and the operation for a run to
	 * the feature that starts the runs only. The connectors have no other name, so no other name can open the same types
	 * to another feature, and no feature has {@code connector::*} in its list, because the 2 names belong to 2 features.
	 */
	@Test
	void onlyTheFeatureOfAGroupNamesTheConnectorTypesForANodeAndForARun() {
		assertOnlyTheFeatureOfAGroupNamesIt(CONNECTORS, CONNECTOR_GROUPS);
	}

	/**
	 * The global variables open the operation for the check of a workflow and the contracts for the facts of the workflows
	 * to the workflows only, the operation for a run to the feature that starts the runs only, and the operations and the
	 * contracts for a connector to the connectors only. They have no other name, so no other name can open the same types
	 * to another feature, and no feature has {@code variables::*} in its list, because the 4 names belong to 3 features.
	 */
	@Test
	void onlyTheFeatureOfAGroupNamesTheGlobalVariableTypesForAWorkflowForARunAndForAConnector() {
		assertOnlyTheFeatureOfAGroupNamesIt(GLOBAL_VARIABLES, GLOBAL_VARIABLE_GROUPS);
	}

	/**
	 * The 2 types are in the package of the feature itself, so the last 2 assertions make sure that the feature name
	 * without a second part does not open them.
	 */
	@Test
	void onlyTheFeatureOfAGroupNamesTheWorkflowTypesForARunAndForATrigger() {
		assertOnlyTheFeatureOfAGroupNamesIt(WORKFLOWS, WORKFLOW_GROUPS);
		assertThat(FEATURES.getModuleByName(WORKFLOWS).orElseThrow().getNamedInterfaces().getUnnamedInterface()
			.contains(WorkflowsForRuns.class)).as("the name of the feature opens the read without an access level")
			.isFalse();
		assertThat(FEATURES.getModuleByName(WORKFLOWS).orElseThrow().getNamedInterfaces().getUnnamedInterface()
			.contains(WorkflowsForTriggers.class)).as("the name of the feature opens the read for a trigger")
			.isFalse();
	}

	/**
	 * The type is in the package of the feature itself, so the last assertion makes sure that the feature name without a
	 * second part does not open it.
	 */
	@Test
	void onlyTheTriggersNameTheStartOfARunWithoutASender() {
		assertOnlyTheFeatureOfAGroupNamesIt(DISPATCHER, DISPATCHER_GROUPS);
		assertThat(FEATURES.getModuleByName(DISPATCHER).orElseThrow().getNamedInterfaces().getUnnamedInterface()
			.contains(RunStartsForTriggers.class)).as("the name of the feature opens the start without a sender")
			.isFalse();
	}

	/**
	 * @param owner  the feature with the types
	 * @param groups each name that opens types of the owner, and the 1 feature that can have that name in its list
	 */
	private static void assertOnlyTheFeatureOfAGroupNamesIt(String owner, Map<String, String> groups) {
		List<String> names = FEATURES.getModuleByName(owner).orElseThrow().getNamedInterfaces().stream()
			.filter(NamedInterface::isNamed)
			.map(NamedInterface::getName)
			.toList();
		List<String> naming = FEATURES.stream()
			.filter(feature -> allowedBy(feature.getBasePackage()).stream()
				.map(name -> name.replace(" ", ""))
				.anyMatch(name -> name.startsWith(owner + "::")))
			.map(feature -> feature.getIdentifier().toString())
			.toList();
		List<String> wrong = FEATURES.stream()
			.flatMap(feature -> allowedBy(feature.getBasePackage()).stream()
				.map(name -> name.replace(" ", ""))
				.filter(name -> !canNameTypesOf(owner, groups, feature.getIdentifier().toString(), name))
				.map(name -> feature.getIdentifier() + " names " + name))
			.toList();

		assertThat(names).as("the names that open types of the feature %s", owner)
			.containsExactlyInAnyOrderElementsOf(groups.keySet());
		assertThat(naming).as("the features that name types of the feature %s", owner)
			.containsExactlyInAnyOrderElementsOf(Set.copyOf(groups.values()));
		assertThat(wrong).as("features that name a group of types of the feature %s for another feature", owner)
			.isEmpty();
	}

	/**
	 * Spring Modulith examines the uses between the features, and not the uses between the packages of 1 feature. In
	 * each feature, the uses between the package of the feature and the packages under it have 1 direction, so no
	 * package uses a package that uses it. A new feature is examined without a change of this test.
	 */
	@ParameterizedTest
	@MethodSource("featurePackages")
	void thePackagesOfTheFeatureMakeNoCycleWhenTheCodeOfCoreIsExamined(String feature) {
		JavaClasses classes = new ClassFileImporter()
			.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages(feature);

		assertThat(classes).as("the classes of " + feature).isNotEmpty();
		slices().assignedFrom(EACH_PACKAGE).should().beFreeOfCycles().check(classes);
	}

	/** @return the package of each feature of core */
	static Stream<String> featurePackages() {
		return FEATURES.stream().map(feature -> feature.getBasePackage().getName());
	}

	private static boolean canName(String feature, String name) {
		return !name.startsWith(SECRETS_NAME)
				|| feature.equals(KEY_GROUPS.get(name.substring(SECRETS_NAME.length())));
	}

	private static boolean canNameTypesOf(String owner, Map<String, String> groups, String feature, String name) {
		String start = owner + "::";
		if (!name.startsWith(start)) {
			return true;
		}
		String group = name.substring(start.length());
		return group.equals(EACH_NAME) ? groups.values().stream().allMatch(feature::equals)
				: feature.equals(groups.get(group));
	}

	private static List<String> allowedBy(JavaPackage featurePackage) {
		return featurePackage.getAnnotation(ApplicationModule.class)
			.map(declaration -> List.of(declaration.allowedDependencies()))
			.orElse(List.of(ApplicationModule.OPEN_TOKEN));
	}

}
