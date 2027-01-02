package io.opencelium.core.workflow.legacy;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.workflow.rules.TemplateFileRules;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loop;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.loopOver;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class ConditionConversionTest {

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			<state> = 'open'                        ; <state> == 'open'
			<state> != "open"                       ; <state> != 'open'
			<state> = <other>                       ; <state> == <other>
			<count> = '5'                           ; <count> == 5
			<count> != 5                            ; <count> != 5
			<code> = '007'                          ; <code> == '007'
			<active> = 'true'                       ; <active> in [true, 'true']
			<active> = 'false'                      ; <active> in [false, 'false']
			<active> = 'null'                       ; <active> in [null, 'null']
			<count> < 5                             ; <count> < 5
			<count> <= '5'                          ; <count> <= 5
			<count> > '-1.5'                        ; <count> > -1.5
			<count> >= <limit>                      ; <count> >= <limit>
			<state> IsNull                          ; <state> !exists
			<state> NotNull                         ; <state> exists
			<tags[*]> IsEmpty                       ; <tags[*]> empty
			<tags> NotEmpty                         ; <tags> !empty
			<tags[*]> Contains 'vip'                ; <tags[*]> contains 'vip'
			<tags[]> Contains <state>               ; <tags[*]> contains <state>
			<ids[*]> Contains '5'                   ; <ids[*]> contains '5'
			<state> Contains <tags[*]>              ; <state> in <tags[*]>
			<tags[*]> ContainsSubStr 'vip'          ; join(compact(<tags[*]>), ' | ') contains 'vip'
			<tags> Contains 'vip'                   ; <tags> contains 'vip'
			<tags> ContainsSubStr 'vip'             ; <tags> contains 'vip'
			<ticket> PropertyExists 'due_date'      ; <ticket> contains 'due_date'
			<state> Like 'op%'                      ; <state> like 'op*'
			<state> Like "%<part>%"                 ; <state> like concat('*', <part>, '*')
			<state> Like "<part>"                   ; <state> like <part>
			<state> AllowList 'op%,new'             ; (<state> like 'op*') || (<state> like 'new')
			`<state> AllowList 'op%\nnew'`          ; (<state> like 'op*') || (<state> like 'new')
			<state> RegExp '[a-z]+\\d'              ; <state> matches '[a-z]+\\\\d'
			<state> Matches "it's"                  ; <state> matches 'it\\'s'
			<count> IsTypeOf 'NUM'                  ; type(<count>) in ['number', 'null']
			<count> IsTypeOf 'STR'                  ; type(<count>) in ['text', 'null']
			<count> IsTypeOf 'BOOL'                 ; type(<count>) in ['boolean', 'null']
			<count> IsTypeOf 'ARR'                  ; type(<count>) in ['list', 'null']
			<count> IsTypeOf NUM                    ; type(<count>) in ['number', 'null']
			<count> IsTypeOf ARR                    ; type(<count>) in ['list', 'null']
			(<state> = 'open')                      ; (<state> == 'open')
			<state> = 'open' && <count> > 5         ; <state> == 'open' && <count> > 5
			<state> = 'open' || <count> > 5         ; <state> == 'open' || <count> > 5
			!(<state> = 'open')                     ; !(<state> == 'open')
			""")
	void convertGivesTheExpressionOfTheTableWhenTheOldConditionHasARow(String old, String expression) {
		assertThat(ConvertedCondition.expressionOf(old)).isEqualTo(ConvertedCondition.newText(expression));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			<tags[*]> NotContains <state>           ; !(<tags[*]> contains <state>)
			<state> NotContains <tags[*]>           ; !(<state> in <tags[*]>)
			<tags[*]> NotContainsSubStr 'vip'       ; !(join(compact(<tags[*]>), ' | ') contains 'vip')
			<ticket> PropertyNotExists 'id'         ; !(<ticket> contains 'id')
			<state> NotLike 'op%'                   ; !(<state> like 'op*')
			<state> DenyList 'open'                 ; !(<state> like 'open')
			<state> DenyList 'op%,new'              ; !((<state> like 'op*') || (<state> like 'new'))
			<active> != 'true'                      ; !(<active> in [true, 'true'])
			""")
	void convertGivesTheOppositeWhenTheOldOperatorIsTheOppositeOfAnotherOne(String old, String expression) {
		ConditionForm.assertSame(ConvertedCondition.expressionOf(old), ConvertedCondition.newText(expression));
	}

	/// `'...'` stands for each pattern: the recorded results of `ConditionResultTest` show which texts it accepts.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			<name> Like 'web_01'                    ; <name> matches '...'
			<name> Like 'a*c'                       ; <name> matches '...'
			<name> NotLike '%web_%'                 ; !(<name> matches '...')
			<name> AllowList 'web%,a_c'             ; (<name> like 'web*') || (<name> matches '...')
			<name> DenyList '*a*,web'               ; !((<name> matches '...') || (<name> like 'web'))
			""")
	void convertGivesMatchesOnlyForAPatternWithAnUnderscoreOrAStarWhenTheOldOperatorHasPatterns(String old,
			String expression) {
		ConditionForm.assertSame(ConvertedCondition.expressionOf(old), ConvertedCondition.newText(expression));
	}

	/// Before `exists` and `empty`, the function of the type would stop the run at a missing value.
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			${ids:array} IsEmpty         ; ({#webhook.body.$.ids} orElse {#webhook.query.$.ids}) empty
			${ticket.ids} NotEmpty       ; ({#webhook.body.$.ticket.ids}) !empty
			${state:string} IsNull       ; ({#webhook.body.$.state} orElse {#webhook.query.$.state}) !exists
			${count:number} NotNull      ; ({#webhook.body.$.count} orElse {#webhook.query.$.count}) exists
			${ids:object} PropertyExists 'id' ; ({#webhook.body.$.ids} orElse {#webhook.query.$.ids}) contains 'id'
			${state:string} = 'open'     ; (text({#webhook.body.$.state} orElse {#webhook.query.$.state})) == 'open'
			${ticket.count:integer} > 5  ; (number({#webhook.body.$.ticket.count})) > 5
			${ok:boolean} = 'true'  ; (boolean({#webhook.body.$.ok} orElse {#webhook.query.$.ok})) in [true, 'true']
			<state> = ${state}           ; <state> == ({#webhook.body.$.state} orElse {#webhook.query.$.state})
			""")
	void convertGivesTheWebhookValueInParenthesesWhenTheOldConditionHasOne(String old, String expression) {
		assertThat(ConvertedCondition.expressionOf(old)).isEqualTo(ConvertedCondition.newText(expression));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{%#FFCFB5.(response).status%} = '200'                ; {#tickets_read_1.rs.status} == 200
			{%#FFCFB5.(response).success.result[0].id%} NotNull  ; {#tickets_read_1.rs.body.$.result[0].id} exists
			{%#FFCFB5.(response).header.$.Location%} Like '%/5'  ; {#tickets_read_1.rs.header.$.Location} like '*/5'
			{%#FFCFB5.(request).body.$.limit%} > 5               ; {#tickets_read_1.rq.body.$.limit} > 5
			{%#FFCFB5.(response).body.$.amp:id%} = 5             ; {#tickets_read_1.rs.body.$['amp:id']} == 5
			{{global.limit.max}} > 5                             ; {#global.limit.$.max} > 5
			""")
	void convertGivesTheReferenceOfAWorkflowWhenTheOldConditionReadsAnotherPart(String old, String expression) {
		assertThat(ConvertedCondition.expressionOf(old)).isEqualTo(expression);
	}

	/// An installation without a script service refuses each script.
	@Test
	void convertGivesTheIndexOfTheLoopAndNoScriptWhenTheOldConditionHasItsLetter() {
		ObjectNode file = withSteps(method("0", "hosts.read").put("color", "#FFCFB5"),
				loopOver("1", "i", "#FFCFB5.(response).body.$.[]"),
				condition("1_0", "{%#FFCFB5.(response).body.$.[i].name%} AllowList 'WEB%,DB%'"));

		ConvertedTemplate converted = ConvertedTemplate.of(file);

		assertThat(converted.node("if_1")).isEqualTo(Map.of("type", "if", "condition",
				"({#hosts_read_1.rs.body.$[{#loop_1.index}].name} like 'WEB*')"
						+ " || ({#hosts_read_1.rs.body.$[{#loop_1.index}].name} like 'DB*')"));
		assertThat(converted.warnings()).isEmpty();
		assertThat(TemplateFileRules.examine(converted.body(), Optional.empty()).errors()).isEmpty();
	}

	@Test
	void convertPermitsAMissingValueWhenTheMethodOfTheOldConditionIsInAnIfThatIsNotAroundIt() {
		ConvertedTemplate converted = ConvertedTemplate
			.of(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), condition("1"),
					method("1_0", "objects.find").put("color", "#9EC798"),
					condition("2", "{%#9EC798.(response).body.$.id%} NotNull")));

		assertThat(converted.node("if_2")).containsEntry("condition", "{#objects_find_1.rs.body.$.id?} exists");
		assertThat(converted.stopScripts()).isEmpty();
	}

	/// An expression has no dates, and the text of a date is no number.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<due> > current_date()", "<due> = current_date('Europe/Berlin')",
			"<state> = 'open' && <due> < current_date_time()", "current_time_mills() > 5",
			"<due> > date_parse('2026-12-24', 'yyyy-MM-dd')", "<due> > '2026-12-24'", "<due> >= \"2026-12-24\"",
			"'2026-12-24' < <due>", "<due> <= '2026-12-24T10:00:00'" })
	void convertGivesAStopScriptWithTheOldTextWhenTheConditionHasADateFunctionOrComparesATypedDate(String old) {
		ConvertedCondition.assertIsAStopScriptWithTheOldText(old);
	}

	/// The old engine gives a result for the type `OBJ` and for a typed list, but they have no rule.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{token} = 'open'", "<state> = {token}", "<state> IsTypeOf 'OBJ'",
			"<state> IsTypeOf OBJ", "<state> AllowList ['open', 'new']", "<state> AllowList ','",
			"#{%5f2c0a1b2c3d4e5f60718293%} = 'open'",
			"{%#00AA11.(response).body.$.state%} = 'open'", "{%#FFCFB5.(response).fail.message%} NotNull",
			"{%#FFCFB5.(response).body.$.result[i].id%} = 5", "<state> Like \"%{%#00AA11.(response).body.$.state%}%\"",
			"<state> = 'open' || ${ticket id:string} = 'open'" })
	void convertGivesAStopScriptWithTheOldTextWhenAPartOfTheConditionHasNoRule(String old) {
		ConvertedCondition.assertIsAStopScriptWithTheOldText(old);
	}

	/// The old engine stops the run at 2 lists, but `contains` of an expression gives a result.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<tags[*]> Contains <vips[*]>", "<tags[]> Contains <vips[]>",
			"<tags[*]> NotContains <vips[]>", "<items[*].id> NotContains <vips[*]>",
			"${ids:array} Contains <vips[*]>",
			"<tags[*]> ContainsSubStr <vips[*]>", "<tags[]> NotContainsSubStr <vips[]>",
			"<state> ContainsSubStr <vips[*]>", "<state> NotContainsSubStr <vips[]>",
			"<state> = 'open' || <tags[*]> Contains <vips[*]>" })
	void convertGivesAStopScriptWithTheOldTextWhenAListIsOnThe2SidesOrAfterContainsSubStr(String old) {
		ConvertedCondition.assertIsAStopScriptWithTheOldText(old);
	}

	/// The value can have commas, and only the old engine divides it into patterns.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "<state> AllowList <other>", "<state> AllowList \"<other>\"",
			"<state> AllowList <states[*]>", "<state> AllowList ${states:string}", "<state> AllowList \"${states}\"",
			"<state> AllowList {{global.states}}", "<state> DenyList <other>", "<state> DenyList \"<other>\"",
			"<state> DenyList <states[]>", "<state> DenyList ${states}" })
	void convertGivesAStopScriptWithTheOldTextWhenThePatternsOfAListAreOnlyAReference(String old) {
		ConvertedCondition.assertIsAStopScriptWithTheOldText(old);
	}

	/// `#E6A8D7` is the color of a method that answers XML.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			xml-response   ; {%#E6A8D7.(response).body.$.state%} = 'open'
			xml-response   ; {%#E6A8D7.(response).success.state%} NotNull
			xml-response   ; <state> Like "%{%#E6A8D7.(response).body.$.state%}%"
			unknown-source ; {%#00AA11.(response).body.$.state%} = 'open'
			unknown-source ; <state> Like "%{%#00AA11.(response).body.$.state%}%"
			unknown-source ; <state> = 'open' || ${ticket id:string} = 'open'
			unknown-source ; {%#FFCFB5.(response).body.$.result[*].["Host address"]%} Contains 'a'
			unknown-round  ; {%#FFCFB5.(response).body.$.result[i].id%} = 5
			two-lists      ; <tags[*]> Contains <vips[*]>
			two-lists      ; <tags[*]> NotContains <vips[]>
			two-lists      ; ${ids:array} Contains <vips[*]>
			two-lists      ; <tags[*]> ContainsSubStr <vips[*]>
			two-lists      ; <state> ContainsSubStr <vips[*]>
			two-lists      ; <state> NotContainsSubStr <vips[]>
			dates          ; <due> > current_date()
			dates          ; <due> = current_date('Europe/Berlin')
			dates          ; <state> = 'open' && <due> < current_date_time()
			dates          ; current_time_mills() > 5
			dates          ; <due> > date_parse('2026-12-24', 'yyyy-MM-dd')
			dates          ; <due> >= "2026-12-24"
			dates          ; '2026-12-24' < <due>
			dates          ; <due> <= '2026-12-24T10:00:00'
			condition      ; <state> > 'open'
			condition      ; {%#FFCFB5.(response).fail.message%} > 'open'
			condition      ; {token} = 'open'
			condition      ; <state> = {token}
			condition      ; <state> IsTypeOf 'OBJ'
			condition      ; <state> AllowList ['open', 'new']
			condition      ; <state> AllowList ','
			condition      ; <state> AllowList <other>
			condition      ; <state> DenyList ${states}
			""")
	void convertGivesTheCauseOfThePartWithoutARuleWhenTheConditionGetsAStopScript(String cause, String old) {
		assertThat(ConvertedCondition.causeOf(old)).isEqualTo(cause);
	}

	@Test
	void convertGivesAStopScriptWhenTheConditionIsNoText() {
		ObjectNode file = ConvertedCondition.fileWith("<state> = 'open'");
		((ObjectNode) file.at("/connection/fromConnector/operators/0")).put("expression", 5);
		ObjectNode withoutACondition = ConvertedCondition.fileWith("<state> = 'open'");
		((ObjectNode) withoutACondition.at("/connection/fromConnector/operators/0")).remove("expression");

		for (ObjectNode withoutAText : List.of(file, withoutACondition)) {
			ConvertedTemplate converted = ConvertedTemplate.of(withoutAText);
			ConvertedCondition.assertIsTheOnlyStopScript(converted);
			assertThat(converted.causes()).isEqualTo(Map.of("/draft/nodes/if_1/condition", "condition"));
		}
	}

	/// An `exists` or `empty` accepts a missing value, so a webhook value has no function of its type there.
	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.fields['k']~%} = 'x'      | {#loop_1.item.$.key} == 'x'
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.fields['k']~%} Like 'x%'  | {#loop_1.item.$.key} like 'x*'
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.fields['k']%} = 'x'       | {#loop_1.item.$.value} == 'x'
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.fields['k'].id%} NotNull  | {#loop_1.item.$.value.id} exists
			{%#FFCFB5.(response).body.$.names%} SplitString ';'  | {%#FFCFB5.(response).body.$.names[k]~%} = 'x'         | {#loop_1.item} == 'x'
			{%#FFCFB5.(response).body.$.names%} SplitString ';'  | {%#FFCFB5.(response).body.$.names[k]~%} NotEmpty      | {#loop_1.item} !empty
			{%#FFCFB5.(response).body.$.names%} SplitString ';'  | {%#FFCFB5.(response).body.$.names[k]~%} Like "%{%#FFCFB5.(response).body.$.state%}" | {#loop_1.item} like concat('*', {#tickets_read_1.rs.body.$.state})
			forin ${fields:object}                               | ${fields[k]~:string} = 'x'                            | (text({#loop_1.item.$.key})) == 'x'
			forin ${fields:object}                               | ${fields['k']:string} IsEmpty                         | ({#loop_1.item.$.value}) empty
			forin ${fields:object}                               | ${fields['k'].size:number} > 5                        | (number({#loop_1.item.$.value.size})) > 5
			${names:string} SplitString ';'                      | ${names[k]~:string} = 'x'                             | (text({#loop_1.item})) == 'x'
			""")
	void convertGivesTheElementOfTheLoopWhenTheConditionReadsIt(String loop, String old, String expression) {
		ConvertedTemplate converted = ConvertedTemplate.of(withAConditionInTheLoop(loop, old));

		assertThat(converted.node("if_1")).containsEntry("condition", expression);
		assertThat(converted.warnings()).isEmpty();
	}

	@ParameterizedTest(name = "{0}: {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.others['k']~%} = 'x'
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.others['k'].id%} NotNull
			forin {%#FFCFB5.(response).body.$.fields%}           | {%#FFCFB5.(response).body.$.fields[k]~%} = 'x'
			{%#FFCFB5.(response).body.$.names%} SplitString ';'  | {%#FFCFB5.(response).body.$.others[k]~%} = 'x'
			{%#FFCFB5.(response).body.$.names%} SplitString ';'  | {%#FFCFB5.(response).body.$.names['k']~%} = 'x'
			{%#FFCFB5.(response).body.$.names%} SplitString ';'  | {%#FFCFB5.(response).body.$.names['k']%} = 'x'
			forin ${fields:object}                               | ${others[k]~:string} = 'x'
			${names:string} SplitString ';'                      | ${names['k']} = 'x'
			""")
	void convertGivesAStopScriptWithTheOldTextWhenTheReferenceOfTheConditionDoesNotFitTheLoop(String loop,
			String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withAConditionInTheLoop(loop, old));

		assertThat(converted.warningTuples())
			.containsExactly(tuple("if_1", "/draft/nodes/if_1/condition", "stop-script"));
		assertThat(converted.scripts().get("/draft/nodes/if_1/condition").get("code")).asString()
			.contains("// " + old + "\n");
	}

	private static ObjectNode withAConditionInTheLoop(String loop, String old) {
		return withSteps(method("0", "tickets.read").put("color", "#FFCFB5"),
				loop("1").put("iterator", "k").put("expression", loop), condition("1_0", old));
	}

}
