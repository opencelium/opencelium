package io.opencelium.execution.script.quickjs;

import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.execution.script.InputName;

/**
 * Writes the JavaScript text that QuickJS reads for the code of 1 script. The code is the body of the function
 * {@code script}, and each input is a parameter of it. The first line of the text also has our own code, which calls this
 * function: it runs before and after the code, in the same sandbox. The code of the script starts in the second line, and
 * {@link QuickJsErrorText} counts with that.
 * <p>
 * The code of a script comes from an OpenCelium user, so our own code does not trust it:
 * <ul>
 * <li>Before the call, it deletes each global name that is not a standard object of JavaScript. One of them is the way of
 * the sandbox to the process, and only our own code has a reference to it. A list of the permitted names also deletes the
 * names that a new version of QuickJS adds.</li>
 * <li>It deletes {@code Error.prepareStackTrace}, because a function there gets each function that is on the call
 * stack. It also deletes {@code Error.stackTraceLimit}, so each error keeps the text with its line.</li>
 * <li>Its variables are in a block, so neither the code nor an {@code eval} in it can name them.</li>
 * <li>After the call, it uses only the functions of JavaScript that it kept before the call. The code can replace each
 * other one.</li>
 * <li>Only the name and the calls of an error leave the sandbox, each with a limit of its length. The text of the error
 * stays in it, because this text can hold an input. The code can change the name and the calls too, so the 2 texts are
 * examined outside.</li>
 * <li>A host function fails with a text that has half of a character, a surrogate without its pair. The code can make such
 * a name, and also such a result with {@code JSON.rawJSON}. So our own code replaces each half in the text that it gives.</li>
 * </ul>
 * QuickJS ends the code with an error when the sandbox has no memory: with a text that {@link QuickJsErrorText} knows,
 * without a text, or with the value {@code null} when it has no memory for the error itself. The code can throw the same
 * values, so our own code gives such an error to a host function of its own, and the process decides.
 */
final class ScriptModule {

	/** The name of the host functions together, for the call from the sandbox. */
	static final String HOST = "script";

	/** The host function that gives the JSON text of the inputs. */
	static final String INPUTS = "inputs";

	/** The host function that gets the JSON text of the result; an empty text when the script gave no value. */
	static final String RESULT = "result";

	/** The host function that gets the error of the code, as {@link QuickJsErrorText#outcomeOf} reads it. */
	static final String ERROR = "error";

	/** The host function that gets an error, as {@link #ERROR} does, when a missing memory can be its cause. */
	static final String POSSIBLE_MEMORY_ERROR = "possibleMemoryError";

	/**
	 * Our own code. {@code JSON.stringify} writes {@code null} for a number that has no JSON form, so the function in it
	 * ends the script at such a number. Each host function after the code ends the sandbox, so no work of a Promise comes
	 * after it. An error before the start of the code ends the sandbox without a host function.
	 */
	private static final String OWN_CODE = """
			{
			  const invoke = java_invoke;
			  const { parse, stringify } = JSON;
			  const { isFinite } = globalThis.Number;
			  const { InternalError, Number, Promise } = globalThis;
			  const { apply } = Reflect;
			  const { slice, startsWith, toWellFormed } = String.prototype;
			  const permitted = [
			    'globalThis', 'Infinity', 'NaN', 'undefined', 'eval', 'isFinite', 'isNaN', 'parseFloat', 'parseInt',
			    'decodeURI', 'decodeURIComponent', 'encodeURI', 'encodeURIComponent', 'escape', 'unescape',
			    'Object', 'Function', 'Boolean', 'Symbol', 'Number', 'BigInt', 'Math', 'Date', 'String', 'RegExp',
			    'Error', 'AggregateError', 'EvalError', 'RangeError', 'ReferenceError', 'SuppressedError', 'SyntaxError',
			    'TypeError', 'URIError', 'InternalError',
			    'Array', 'Map', 'Set', 'WeakMap', 'WeakSet', 'Iterator', 'JSON', 'Reflect', 'Proxy', 'Promise',
			    'ArrayBuffer', 'SharedArrayBuffer', 'DataView', 'Int8Array', 'Uint8Array', 'Uint8ClampedArray',
			    'Int16Array', 'Uint16Array', 'Int32Array', 'Uint32Array', 'BigInt64Array', 'BigUint64Array',
			    'Float16Array', 'Float32Array', 'Float64Array', 'DisposableStack', 'AsyncDisposableStack'
			  ];
			  for (const name of Reflect.ownKeys(globalThis)) {
			    if (!permitted.includes(name)) { delete globalThis[name]; }
			  }
			  delete Error.prepareStackTrace;
			  delete Error.stackTraceLimit;
			  globalThis.console = { debug() { }, error() { }, info() { }, log() { }, warn() { } };
			  const code = script;
			  script = undefined;
			  const call = inputs => code(ARGUMENTS);
			  const noJson = {};
			  const textOf = (error, field) => {
			    try {
			      const text = error[field];
			      return typeof text === 'string' ? apply(slice, text, [0, 2000]) : '';
			    } catch { return ''; }
			  };
			  const canBeTheMemory = error => {
			    try {
			      const { message } = error;
			      return message === '' ? error instanceof InternalError : apply(startsWith, message, ['NO_MEMORY_TEXT']);
			    } catch { return error === null; }
			  };
			  let values = parse(invoke('HOST', 'INPUTS', ''));
			  let end = 'RESULT';
			  let text = '';
			  try {
			    const value = call(values);
			    values = undefined;
			    if (!(value instanceof Promise)) {
			      text = stringify(value, (_, part) => {
			        if ((typeof part === 'number' || part instanceof Number) && !isFinite(+part)) { throw noJson; }
			        return part;
			      }) ?? '';
			    }
			  } catch (error) {
			    if (error !== noJson) {
			      end = canBeTheMemory(error) ? 'POSSIBLE_MEMORY_ERROR' : 'CODE_ERROR';
			      text = textOf(error, 'name') + '\\n' + textOf(error, 'stack');
			    }
			  }
			  invoke('HOST', end, apply(toWellFormed, text, []));
			}""".lines()
		.map(String::strip)
		.collect(Collectors.joining(" "))
		.replace("HOST", HOST)
		.replace("INPUTS", INPUTS)
		.replace("RESULT", RESULT)
		.replace("CODE_ERROR", ERROR)
		.replace("POSSIBLE_MEMORY_ERROR", POSSIBLE_MEMORY_ERROR)
		.replace("NO_MEMORY_TEXT", QuickJsErrorText.OUT_OF_MEMORY);

	private ScriptModule() {
	}

	/** @return the text with the code as the body of a function, which a run of the script uses */
	static String asFunction(String code, List<InputName> inputs) {
		String values = inputs.stream().map(input -> "inputs." + input.text()).collect(Collectors.joining(", "));
		return OWN_CODE.replace("ARGUMENTS", values) + " function " + functionWith(code, inputs);
	}

	/** @return the text with the code as the body of a method, only for the examination of the code */
	static String asMethod(String code, List<InputName> inputs) {
		return "const object = { " + functionWith(code, inputs) + " };";
	}

	private static String functionWith(String code, List<InputName> inputs) {
		String parameters = inputs.stream().map(InputName::text).collect(Collectors.joining(", "));
		return "script(" + parameters + ") {\n" + code + "\n}";
	}

}
