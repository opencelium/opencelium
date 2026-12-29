package io.opencelium.execution.script.quickjs;

import java.util.List;
import java.util.stream.Collectors;

import io.opencelium.execution.script.InputName;

/**
 * The code comes from an OpenCelium user and runs in the sandbox of our own code. So our own code first deletes each
 * global name that is not in its list of permitted names: {@code java_invoke} is the way to the process.
 */
final class ScriptModule {

	static final String HOST = "script";

	static final String INPUTS = "inputs";

	/** Each text goes through {@code toWellFormed}: the call fails with a half of a surrogate pair from the code. */
	static final String RESULT = "result";

	/** Gets only the name and the calls of an error, and never its text, because the text can hold an input. */
	static final String ERROR = "error";

	/** Without memory, QuickJS throws "out of memory", an error without a text, or {@code null}. */
	static final String POSSIBLE_MEMORY_ERROR = "possibleMemoryError";

	/**
	 * Its variables are in a block, so that the code cannot name them. After the call, it must use only functions that
	 * it kept before the call, because the code can replace each other one. A function in {@code prepareStackTrace}
	 * would get each function on the call stack, so it is deleted.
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

	static String asFunction(String code, List<InputName> inputs) {
		String values = inputs.stream().map(input -> "inputs." + input.text()).collect(Collectors.joining(", "));
		return OWN_CODE.replace("ARGUMENTS", values) + " function " + functionWith(code, inputs);
	}

	/** The object is the value of a variable, because QuickJS refuses some correct code after a parenthesis. */
	static String asMethod(String code, List<InputName> inputs) {
		return "const object = { " + functionWith(code, inputs) + " };";
	}

	/** The code must start in line 2: {@link QuickJsErrorText} knows a call of our own code by line 1. */
	private static String functionWith(String code, List<InputName> inputs) {
		String parameters = inputs.stream().map(InputName::text).collect(Collectors.joining(", "));
		return "script(" + parameters + ") {\n" + code + "\n}";
	}

}
