package io.github.xiaoyuto233.quotadeck.engine.js

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sandboxed embedded QuickJS runtime backed by `io.github.dokar3:quickjs-kt`.
 *
 * Security invariants:
 * - Fresh QuickJs context per evaluation (no shared global state between accounts/scripts).
 * - Zero network, filesystem, or Android host bindings exposed to JS.
 * - Strict heap memory cap (16 MiB), stack cap (512 KiB), and coroutine timeout guard.
 */
@Singleton
class QuickJsEvaluatorImpl @Inject constructor() : JsScriptEvaluator {

    override suspend fun evaluateToJson(jsCode: String, timeoutMs: Long): String {
        val quickJs = QuickJs.create(Dispatchers.Default)
        try {
            quickJs.memoryLimit = MAX_MEMORY_BYTES
            quickJs.maxStackSize = MAX_STACK_BYTES
            return withTimeout(timeoutMs) {
                quickJs.evaluate<String>(code = jsCode, filename = "quotadeck_script.js")
            }
        } catch (ex: TimeoutCancellationException) {
            throw JsEvaluationException(
                message = "JavaScript execution exceeded ${timeoutMs}ms timeout",
                isTimeout = true,
                cause = ex,
            )
        } catch (ex: QuickJsException) {
            throw JsEvaluationException(
                message = ex.message ?: "JavaScript runtime error",
                isTimeout = false,
                cause = ex,
            )
        } finally {
            runCatching { quickJs.close() }
        }
    }

    companion object {
        private const val MAX_MEMORY_BYTES: Long = 16L * 1024L * 1024L
        private const val MAX_STACK_BYTES: Long = 512L * 1024L
    }
}
